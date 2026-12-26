/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.log4j.chainsaw.source;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent.TimeOrigin;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.JavaStackTrace;
import org.apache.log4j.chainsaw.logevents.Level;

/** Recognises each header independently, since one stream can contain several layouts. */
final class TextLogParser {
    private static final String LEVEL = "(TRACE|DEBUG|INFO|WARN|ERROR|FATAL)";
    private static final String THREAD = "\\[([^\\]]++)\\]";
    private static final String LOGGER = "([\\w.$-]++)\\s++[-:] ?";
    private static final Pattern SIMPLE = Pattern.compile(LEVEL + "\\s++" + LOGGER);
    private static final Pattern TIME = Pattern.compile(
            "((?:\\d{4}-\\d\\d-\\d\\d[T ])?\\d\\d:\\d\\d:\\d\\d(?:[.,]\\d{1,9})?(?:Z|[+-]\\d\\d:\\d\\d)?)\\s++");
    private static final Pattern THREAD_FIRST = Pattern.compile(THREAD + "\\s++" + LEVEL + "\\s++" + LOGGER);
    private static final String BOOT_PREFIX = LEVEL + "\\s++\\d++\\s++---\\s++";
    private static final String THREAD_LOGGER = THREAD + "\\s++" + LOGGER;
    private static final List<Pattern> LEVEL_FIRST = List.of(
            Pattern.compile(LEVEL + "\\s++" + THREAD_LOGGER),
            Pattern.compile(BOOT_PREFIX + THREAD_LOGGER),
            Pattern.compile(BOOT_PREFIX + "\\[[^\\]]*+\\]\\s++" + THREAD_LOGGER));

    private final String source;
    String journalCursor;
    private final StringBuilder message = new StringBuilder();
    private Header pending;
    private JulHeader julHeader;
    private Instant julRecorded;
    private String julLevel;

    record Header(ChainsawLoggingEventBuilder builder, int bodyOffset) {}

    private final JavaLayout layout;

    TextLogParser(String source) {
        this(source, null);
    }

    TextLogParser(String source, JavaLayout layout) {
        this.layout = layout;
        this.source = source;
    }

    boolean hasPending() {
        return pending != null || julHeader != null;
    }

    void accept(byte[] bytes, int start, int end, List<ChainsawLoggingEvent> output) {
        accept(bytes, start, end, output, null);
    }

    void accept(byte[] bytes, int start, int end, List<ChainsawLoggingEvent> output, Instant recorded) {
        if (layout == null || layout.paths != null) {
            int first = start;
            while (first < end && (bytes[first] == ' ' || bytes[first] == '\t' || bytes[first] == '\r')) first++;
            if (first < end && bytes[first] == '{') {
                // JsonCursor requires one complete byte array. Reuse an assembled line when possible.
                byte[] line = start == 0 && end == bytes.length ? bytes : Arrays.copyOfRange(bytes, start, end);
                acceptJson(line, output, recorded);
                return;
            }
        }
        accept(new String(bytes, start, end - start, StandardCharsets.UTF_8), output, recorded);
    }

    // A header completes the previous event. Plain lines can be delivered immediately.
    void accept(String line, List<ChainsawLoggingEvent> output) {
        accept(line, output, null);
    }

    private void accept(String line, List<ChainsawLoggingEvent> output, Instant recorded) {
        journalCursor = null;
        if (julHeader != null) {
            int colon = line.indexOf(':');
            if (colon > 0 && colon <= 20) {
                String label = line.substring(0, colon);
                var builder = julHeader.event(label, source);
                if (builder != null) {
                    message.append(julHeader.line()).append('\n');
                    pending = new Header(builder, message.length());
                    message.append(line);
                    julLevel = label;
                    julHeader = null;
                    return;
                }
            }
            finish(output);
        }
        if (layout == null) {
            JulHeader candidate = JulHeader.parse(line);
            if (candidate != null) {
                finish(output);
                julHeader = candidate;
                julRecorded = recorded;
                return;
            }
        }
        if (julLevel != null && line.isEmpty() && message.indexOf("\n", pending.bodyOffset()) >= 0) {
            finish(output);
            return;
        }
        if ((layout != null && layout.paths != null)
                || (layout == null && line.stripLeading().startsWith("{"))) {
            acceptJson(line.getBytes(StandardCharsets.UTF_8), output, recorded);
            return;
        }

        Header header = layout == null ? header(line, recorded) : layout.match(line, recorded);
        boolean throwable = JavaStackTrace.isThrowable(line);
        if (header == null
                && pending != null
                && message.length() + line.length() < 1024 * 1024
                && (throwable
                        || line.startsWith("\t")
                        || line.startsWith(" ")
                        || line.startsWith("Caused by:")
                        || line.startsWith("Suppressed:"))) {
            message.append('\n').append(line);
            return;
        }
        finish(output);
        if (header == null) {
            var plain = new ChainsawLoggingEventBuilder()
                    .setTimestamp(recorded)
                    .setLogger(source)
                    .setLevel(throwable ? Level.ERROR : Level.INFO);
            if (!throwable) {
                output.add(plain.setMessage(line).create());
                return;
            }
            header = new Header(plain, 0);
        }
        pending = header;
        message.append(line);
    }

    private void acceptJson(byte[] line, List<ChainsawLoggingEvent> output, Instant recorded) {
        journalCursor = null;
        finish(output);
        ChainsawLoggingEvent event = jsonEntry(line, recorded);
        if (event == null) {
            event = new ChainsawLoggingEventBuilder()
                    .setTimestamp(recorded)
                    .setLogger(source)
                    .setLevel(Level.INFO)
                    .setMessage(new String(line, StandardCharsets.UTF_8))
                    .create();
        }
        output.add(event);
    }

    ChainsawLoggingEvent jsonEntry(byte[] line) {
        return jsonEntry(line, null);
    }

    private ChainsawLoggingEvent jsonEntry(byte[] line, Instant recorded) {
        try {
            if (layout != null && layout.paths != null)
                return log4jEntry(JsonLogReader.read(line, layout.paths), line, recorded);
            Map<?, ?> fields = JsonLogReader.read(line);
            if (fields.containsKey("__REALTIME_TIMESTAMP")) {
                long micros = Long.parseLong(String.valueOf(fields.get("__REALTIME_TIMESTAMP")));
                return journalEntry(fields, micros);
            }
            boolean ecs = fields.containsKey("@timestamp")
                    || (!fields.containsKey("loggerName")
                            && (fields.containsKey("log.level") || fields.get("log") instanceof Map<?, ?>));
            return ecs ? ecsEntry(fields, line, recorded) : log4jEntry(fields, line, recorded);
        } catch (RuntimeException invalid) {
            // Keep the original line when parsing or field conversion fails.
            return null;
        }
    }

    private static String ecsField(Map<?, ?> fields, String key) {
        if (fields.containsKey(key)) return (String) fields.get(key);
        Object value = fields;
        for (String part : key.split("\\.")) {
            if (!(value instanceof Map<?, ?> nested)) return null;
            value = nested.get(part);
        }
        return (String) value;
    }

    private static ChainsawLoggingEvent ecsEntry(Map<?, ?> fields, byte[] line, Instant recorded) {
        String logger = ecsField(fields, "log.logger");
        String severity = ecsField(fields, "log.level");
        String message = (String) fields.get("message");
        if (message == null || logger == null || severity == null) return null;
        String stack = ecsField(fields, "error.stack_trace");
        if (stack != null && !stack.isBlank()) message += "\n" + stack;
        var builder = new ChainsawLoggingEventBuilder()
                .setTimestamp(
                        fields.containsKey("@timestamp") ? Instant.parse((String) fields.get("@timestamp")) : recorded)
                .setLevelFromString(severity.toUpperCase(Locale.ROOT))
                .setLogger(logger)
                .setThreadName(ecsField(fields, "process.thread.name"))
                .setContextOrigin("ECS")
                .setMessage(message)
                .setOriginalJson(line);
        for (String key : List.of("trace.id", "span.id", "transaction.id")) {
            String value = ecsField(fields, key);
            if (value != null) builder.addMDCEntry(key, value);
        }
        String service = ecsField(fields, "service.name");
        if (service != null) builder.addMDCEntry("service.name", service);
        var event = builder.create();
        if (service != null) event.setProperty("SERVICE", service);
        return event;
    }

    private ChainsawLoggingEvent log4jEntry(Map<?, ?> fields, byte[] line, Instant recorded) {
        if (!(fields.get("message") instanceof String)
                || !(fields.get("loggerName") instanceof String)
                || !(fields.get("level") instanceof String)) return null;
        Instant timestamp;
        if (fields.get("time") instanceof String iso) timestamp = Instant.parse(iso);
        else if (fields.get("time") instanceof Number millis) timestamp = Instant.ofEpochMilli(millis.longValue());
        else if (fields.get("instant") instanceof Map<?, ?> instant) {
            long seconds = Long.parseLong(String.valueOf(instant.get("epochSecond")));
            int nanos = Integer.parseInt(String.valueOf(instant.get("nanoOfSecond")));
            if (nanos < 0 || nanos >= 1000000000) return null;
            timestamp = Instant.ofEpochSecond(seconds, nanos);
        } else if (layout == null
                && !fields.containsKey("instant")
                && !fields.containsKey("timeMillis")
                && fields.get("contextMap") instanceof Map<?, ?>) {
            timestamp = recorded;
        } else {
            timestamp = Instant.ofEpochMilli(Long.parseLong(String.valueOf(fields.get("timeMillis"))));
        }
        String message = (String) fields.get("message");
        if (fields.get("thrown") instanceof String stack && !stack.isBlank()) message += "\n" + stack;
        var builder = new ChainsawLoggingEventBuilder()
                .setTimestamp(timestamp)
                .setLevelFromString(((String) fields.get("level")).toUpperCase(Locale.ROOT))
                .setLogger((String) fields.get("loggerName"))
                .setThreadName((String) fields.get("thread"))
                .setMessage(message)
                .setOriginalJson(line);
        if (fields.get("ndc") instanceof String ndc) builder.setNDC(ndc);
        if (fields.get("contextStack") instanceof List<?> stack)
            builder.setContextStack(stack.stream().map(String.class::cast).toList());
        if (fields.get("contextMap") != null) {
            builder.setContextOrigin(layout == null ? "Thread Context map" : "JSON mapping");
            Map<?, ?> context = (Map<?, ?>) fields.get("contextMap");
            for (var entry : context.entrySet()) {
                if (entry.getValue() != null) builder.addMDCEntry((String) entry.getKey(), (String) entry.getValue());
            }
        }
        return builder.create();
    }

    private ChainsawLoggingEvent journalEntry(Map<?, ?> fields, long micros) {
        String text = fields.get("MESSAGE") instanceof String messageText ? messageText : null;
        if (text == null && fields.get("__CURSOR") instanceof String) {
            text = "[Journal message unavailable]";
        }
        if (text == null) {
            return null;
        }
        Level level =
                switch (String.valueOf(fields.get("PRIORITY"))) {
                    case "0", "1", "2", "3" -> Level.ERROR;
                    case "4" -> Level.WARN;
                    case "7" -> Level.DEBUG;
                    default -> Level.INFO;
                };
        ChainsawLoggingEvent event = new ChainsawLoggingEventBuilder()
                .setTimestamp(Instant.ofEpochSecond(micros / 1000000, micros % 1000000 * 1000))
                .setLogger(source)
                .setLevel(level)
                .setMessage(text)
                .create();
        // For manager messages UNIT identifies the subject, while _SYSTEMD_UNIT can be init.scope.
        Object unit = fields.get("USER_UNIT");
        if (unit == null) unit = fields.get("_SYSTEMD_USER_UNIT");
        if (unit == null || "init.scope".equals(unit)) unit = fields.get("_SYSTEMD_UNIT");
        if (unit == null || "init.scope".equals(unit)) {
            unit = fields.get("UNIT");
        }
        if (unit instanceof String && !((String) unit).isBlank()) {
            event.setProperty("SERVICE", (String) unit);
        }
        if (fields.get("__CURSOR") instanceof String) {
            journalCursor = (String) fields.get("__CURSOR");
        }
        return event;
    }

    void finish(List<ChainsawLoggingEvent> output) {
        if (julHeader != null) {
            output.add(new ChainsawLoggingEventBuilder()
                    .setTimestamp(julRecorded)
                    .setLogger(source)
                    .setLevel(Level.INFO)
                    .setMessage(julHeader.line())
                    .create());
            julHeader = null;
        }
        if (pending != null) {
            var event = pending.builder()
                    .setMessage(message.toString(), pending.bodyOffset())
                    .create();
            if (julLevel != null) {
                event.setProperty("JUL_LEVEL", julLevel);
                julLevel = null;
            }
            output.add(event);
            pending = null;
            message.setLength(0);
        }
    }

    private Header header(String line, Instant recorded) {
        Matcher simple = SIMPLE.matcher(line);
        if (simple.lookingAt()) {
            return new Header(
                    new ChainsawLoggingEventBuilder()
                            .setTimestamp(recorded)
                            .setLevelFromString(simple.group(1))
                            .setLogger(simple.group(2)),
                    simple.end());
        }
        Matcher time = TIME.matcher(line);
        if (!time.lookingAt()) {
            return null;
        }
        Matcher fields = THREAD_FIRST.matcher(line).region(time.end(), line.length());
        boolean threadFirst = fields.lookingAt();
        if (!threadFirst) {
            boolean found = false;
            for (Pattern layout : LEVEL_FIRST) {
                fields = layout.matcher(line).region(time.end(), line.length());
                if (fields.lookingAt()) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return null;
            }
        }
        try {
            String value = time.group(1);
            // A clock alone does not identify a day or the container's time zone.
            boolean useDocker = recorded != null && value.charAt(2) == ':';
            return new Header(
                    new ChainsawLoggingEventBuilder()
                            .setTimestamp(
                                    useDocker ? recorded : timestamp(value),
                                    useDocker ? TimeOrigin.RECORDED : timeOrigin(value))
                            .setLevelFromString(fields.group(threadFirst ? 2 : 1))
                            .setThreadName(fields.group(threadFirst ? 1 : 2).trim())
                            .setLogger(fields.group(3)),
                    fields.end());
        } catch (DateTimeParseException invalidTime) {
            return null;
        }
    }

    private static TimeOrigin timeOrigin(String value) {
        return value.endsWith("Z") || value.indexOf('+', 11) >= 0 || value.indexOf('-', 11) >= 0
                ? TimeOrigin.RECORDED
                : TimeOrigin.LOCAL;
    }

    private static Instant timestamp(String value) {
        String iso = value.replace(',', '.').replace(' ', 'T');
        ZoneId zone = ZoneId.systemDefault();
        if (iso.charAt(2) == ':') {
            return LocalTime.parse(iso).atDate(LocalDate.now(zone)).atZone(zone).toInstant();
        }
        if (timeOrigin(iso) == TimeOrigin.RECORDED) {
            return OffsetDateTime.parse(iso).toInstant();
        }
        return LocalDateTime.parse(iso).atZone(zone).toInstant();
    }
}

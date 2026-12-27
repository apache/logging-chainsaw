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
    private static final Pattern LOGGER_FIRST = Pattern.compile(LEVEL + "\\s++\\[([\\w.$-]++)\\]-\\{([^}]++)}-");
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
    private String pendingService;
    private StringBuilder original;
    private JulHeader julHeader;
    private Instant julRecorded;
    private String julLevel;

    record Header(ChainsawLoggingEventBuilder builder, int bodyOffset) {}

    private JavaLayout layout;
    private final StreamDate dates = new StreamDate();

    void changeLayout(JavaLayout next, List<ChainsawLoggingEvent> output) {
        finish(output);
        layout = next;
    }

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
                acceptJson(line, output, recorded, null, null);
                return;
            }
        }
        accept(new String(bytes, start, end - start, StandardCharsets.UTF_8), output, recorded);
    }

    // A header completes the previous event. Plain lines can be delivered immediately.
    void accept(String line, List<ChainsawLoggingEvent> output) {
        accept(line, output, null);
    }

    private void accept(String raw, List<ChainsawLoggingEvent> output, Instant recorded) {
        String line = ContainerLog.stripColor(raw);
        var prefix = ContainerLog.composePrefix(line);
        String service = prefix == null ? null : prefix.group(1);
        if (prefix != null) line = line.substring(prefix.end());
        if (!java.util.Objects.equals(service, pendingService)) finish(output);
        journalCursor = null;
        if (julHeader != null) {
            int colon = line.indexOf(':');
            if (colon > 0 && colon <= 20) {
                String label = line.substring(0, colon);
                var builder = julHeader.event(label, source);
                if (builder != null) {
                    appendOriginal(julHeader.line(), line, raw);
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
                beginOriginal(line, raw, service);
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
            acceptJson(line.getBytes(StandardCharsets.UTF_8), output, recorded, raw == line ? null : raw, service);
            return;
        }

        if (layout == null) {
            var logfmt = ContainerLog.logfmt(line, recorded);
            if (logfmt != null) {
                finish(output);
                var event = logfmt.setOriginalText(raw).create();
                if (service != null) event.setProperty("SERVICE", service);
                output.add(event);
                return;
            }
        }
        Header header = layout == null ? header(line, recorded) : layout.match(line, recorded, dates);
        boolean throwable = JavaStackTrace.isThrowable(line);
        if (header == null
                && pending != null
                && (original == null ? message.length() : original.length()) + raw.length() < 1024 * 1024
                && (throwable
                        || line.startsWith("\t")
                        || line.startsWith(" ")
                        || line.startsWith("Caused by:")
                        || line.startsWith("Suppressed:"))) {
            appendOriginal(message, line, raw);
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
                plain.setMessage(line);
                if (raw != line) plain.setOriginalText(raw);
                var event = plain.create();
                if (service != null) event.setProperty("SERVICE", service);
                output.add(event);
                return;
            }
            header = new Header(plain, 0);
        }
        beginOriginal(line, raw, service);
        pending = header;
        message.append(line);
    }

    private void beginOriginal(String line, String raw, String service) {
        pendingService = service;
        if (line != raw) original = new StringBuilder(raw);
    }

    private void appendOriginal(CharSequence previous, String line, String raw) {
        if (original == null && raw != line) original = new StringBuilder(previous);
        if (original != null) original.append('\n').append(raw);
    }

    private ChainsawLoggingEvent complete(ChainsawLoggingEventBuilder builder) {
        if (original != null) builder.setOriginalText(original.toString());
        var event = builder.create();
        if (pendingService != null) event.setProperty("SERVICE", pendingService);
        original = null;
        pendingService = null;
        return event;
    }

    private void acceptJson(
            byte[] line, List<ChainsawLoggingEvent> output, Instant recorded, String raw, String service) {
        journalCursor = null;
        finish(output);
        // Keep the byte-array fast path for ordinary JSON. Only wrapped lines need a separate original.
        byte[] input = raw == null ? line : raw.getBytes(StandardCharsets.UTF_8);
        ChainsawLoggingEvent event = jsonEntry(line, recorded, input);
        if (event == null) {
            var plain = new ChainsawLoggingEventBuilder()
                    .setTimestamp(recorded)
                    .setLogger(source)
                    .setLevel(Level.INFO)
                    .setMessage(new String(line, StandardCharsets.UTF_8));
            if (raw != null) plain.setOriginalJson(input);
            event = plain.create();
        }
        if (service != null) event.setProperty("SERVICE", service);
        output.add(event);
    }

    ChainsawLoggingEvent jsonEntry(byte[] line) {
        return jsonEntry(line, null, line);
    }

    private ChainsawLoggingEvent jsonEntry(byte[] line, Instant recorded, byte[] input) {
        try {
            if (layout != null && layout.paths != null)
                return log4jEntry(JsonLogReader.read(line, layout.paths), input, recorded);
            Map<?, ?> fields = JsonLogReader.read(line);
            if (fields.containsKey("__REALTIME_TIMESTAMP")) {
                long micros = Long.parseLong(String.valueOf(fields.get("__REALTIME_TIMESTAMP")));
                return journalEntry(fields, micros, input == line ? null : input);
            }
            boolean ecs = fields.containsKey("@timestamp")
                    || (!fields.containsKey("loggerName")
                            && (fields.containsKey("log.level") || fields.get("log") instanceof Map<?, ?>));
            return ecs ? ecsEntry(fields, input, recorded) : log4jEntry(fields, input, recorded);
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

    private ChainsawLoggingEvent journalEntry(Map<?, ?> fields, long micros, byte[] wrapped) {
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
        var builder = new ChainsawLoggingEventBuilder()
                .setTimestamp(Instant.ofEpochSecond(micros / 1000000, micros % 1000000 * 1000))
                .setLogger(source)
                .setLevel(level)
                .setMessage(text);
        if (wrapped != null) builder.setOriginalJson(wrapped);
        var event = builder.create();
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
            output.add(complete(new ChainsawLoggingEventBuilder()
                    .setTimestamp(julRecorded)
                    .setLogger(source)
                    .setLevel(Level.INFO)
                    .setMessage(julHeader.line())));
            julHeader = null;
        }
        if (pending != null) {
            var event = complete(pending.builder().setMessage(message.toString(), pending.bodyOffset()));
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
        int threadGroup = threadFirst ? 1 : 2;
        int loggerGroup = 3;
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
                fields = LOGGER_FIRST.matcher(line).region(time.end(), line.length());
                if (!fields.lookingAt()) return null;
                threadGroup = 3;
                loggerGroup = 2;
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
                            .setThreadName(fields.group(threadGroup).trim())
                            .setLogger(fields.group(loggerGroup)),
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

    /** Infer a day only across a midnight boundary. A late line must not advance the day twice. */
    static final class StreamDate {
        private LocalDate day;
        private LocalTime previous;
        private boolean rolledOver;

        Instant resolve(LocalTime time, ZoneId zone) {
            LocalDate today = LocalDate.now(zone);
            if (day == null) day = today;
            if (previous != null) {
                if (previous.getHour() == 23 && time.getHour() == 0) {
                    day = day.plusDays(1);
                    rolledOver = true;
                } else if (rolledOver && previous.getHour() == 0 && time.getHour() == 23) {
                    return day.minusDays(1).atTime(time).atZone(zone).toInstant();
                } else if (time.getHour() != 0) {
                    rolledOver = false;
                }
            }
            // A quiet live stream can skip the entire midnight window.
            if (day.isBefore(today)) day = today;
            previous = time;
            return day.atTime(time).atZone(zone).toInstant();
        }
    }

    private Instant timestamp(String value) {
        String iso = value.replace(',', '.').replace(' ', 'T');
        ZoneId zone = ZoneId.systemDefault();
        if (iso.charAt(2) == ':') {
            return dates.resolve(LocalTime.parse(iso), zone);
        }
        if (timeOrigin(iso) == TimeOrigin.RECORDED) {
            return OffsetDateTime.parse(iso).toInstant();
        }
        return LocalDateTime.parse(iso).atZone(zone).toInstant();
    }
}

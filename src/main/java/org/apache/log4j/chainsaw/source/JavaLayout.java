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

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent.TimeOrigin;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;

/** A single-line layout. Only converter names are interpreted. User literals are never regular expressions. */
public final class JavaLayout {
    public enum Dialect {
        LOG4J2,
        LOGBACK,
        JSON
    }

    private final List<Field> fields = new ArrayList<>();
    private final String prefix;
    final JsonPaths paths;
    private final Dialect dialect;
    private final String pattern;

    public String pattern() {
        return pattern;
    }

    public Dialect dialect() {
        return dialect;
    }

    private static final class Field {
        final String name;
        final String option;
        final int width;
        final String delimiter;
        final DateTimeFormatter date;

        Field(String name, String option, int width, String delimiter) {
            this.name = name;
            this.option = option;
            this.width = width;
            this.delimiter = delimiter;
            date = name.equals("date")
                    ? DateTimeFormatter.ofPattern(option.replace("yyyy", "uuuu"), Locale.ROOT)
                            .withResolverStyle(ResolverStyle.STRICT)
                    : null;
        }
    }

    public static JavaLayout compile(Dialect dialect, String pattern) {
        return new JavaLayout(dialect, pattern);
    }

    private static int nextConverter(String pattern, int from) {
        int position = pattern.indexOf('%', from);
        while (position >= 0 && pattern.startsWith("%%", position)) {
            position = pattern.indexOf('%', position + 2);
        }
        return position;
    }

    private JavaLayout(Dialect dialect, String pattern) {
        if (pattern.length() > 1024) throw new IllegalArgumentException("Use at most 1024 characters.");
        this.dialect = dialect;
        this.pattern = pattern;
        paths = dialect == Dialect.JSON ? JsonPaths.compile(pattern) : null;
        if (paths != null) {
            prefix = "";
            return;
        }
        int start = nextConverter(pattern, 0);
        if (start < 0) throw new IllegalArgumentException("Enter a layout with converters.");
        prefix = pattern.substring(0, start).replace("%%", "%");
        Set<String> seen = new HashSet<>();
        while (start >= 0) {
            int end = start + 1;
            if (pattern.startsWith("-", end)) end++;
            int digits = end;
            while (end < pattern.length() && Character.isDigit(pattern.charAt(end))) end++;
            if (end - digits > 2 || (digits > start + 1 && end == digits))
                throw new IllegalArgumentException("Invalid padding at " + start);
            int width = end == digits ? 0 : Integer.parseInt(pattern.substring(start + 1, end));
            int keyStart = end;
            while (end < pattern.length() && Character.isLetter(pattern.charAt(end))) end++;
            String key = pattern.substring(keyStart, end);
            String option = null;
            if (pattern.startsWith("{", end)) {
                int close = pattern.indexOf('}', end + 1);
                if (close < 0) throw new IllegalArgumentException("Missing } for %" + key);
                option = pattern.substring(end + 1, close);
                end = close + 1;
            }
            int next = nextConverter(pattern, end);
            String delimiter =
                    pattern.substring(end, next < 0 ? pattern.length() : next).replace("%%", "%");
            String name;
            switch (key) {
                case "d":
                case "date":
                    name = "date";
                    if (option == null) option = "yyyy-MM-dd HH:mm:ss,SSS";
                    if (!option.matches("(yyyy-MM-dd( |'T'))?HH:mm:ss([.,]SSS)?"))
                        throw new IllegalArgumentException(
                                "Use HH:mm:ss with optional milliseconds and yyyy-MM-dd date.");
                    break;
                case "level":
                case "p":
                    name = "level";
                    break;
                case "thread":
                case "t":
                    name = "thread";
                    break;
                case "logger":
                case "c":
                    name = "logger";
                    break;
                case "msg":
                case "m":
                case "message":
                    name = "message";
                    break;
                case "X":
                case "mdc":
                    if (key.equals("mdc") && dialect != Dialect.LOGBACK)
                        throw new IllegalArgumentException("Use %X{key} for Log4j 2.");
                    if (option == null || option.isBlank()) throw new IllegalArgumentException("Specify an MDC key.");
                    name = "context";
                    break;
                case "n":
                    if (!pattern.substring(start).equals("%n"))
                        throw new IllegalArgumentException("Place %n at the end.");
                    start = -1;
                    continue;
                default:
                    throw new IllegalArgumentException("Unsupported converter %" + key);
            }
            if (!seen.add(name.equals("context") ? "context:" + option : name))
                throw new IllegalArgumentException("Repeated field " + name);
            if (option != null && !name.equals("date") && !name.equals("context"))
                throw new IllegalArgumentException("Cannot restore abbreviated or modified " + name);
            if (width != 0 && !name.equals("level")) throw new IllegalArgumentException("Only levels support padding.");
            if (name.equals("message")) {
                if (!delimiter.isEmpty()
                        || (next >= 0 && !pattern.substring(next).equals("%n")))
                    throw new IllegalArgumentException("End with %msg or %msg%n.");
            } else if (delimiter.isEmpty())
                throw new IllegalArgumentException("Separate adjacent fields with a literal.");
            fields.add(new Field(name, option, width, delimiter));
            start = next;
        }
        if (!seen.containsAll(List.of("date", "level", "logger", "message")))
            throw new IllegalArgumentException("Include date, level, logger and message.");
    }

    /** Use the same structured reader as automatic detection for a single JSON record. */
    public static String previewJson(String line) {
        return previewJson(ContainerLog.previewLine(line), null);
    }

    private static String previewJson(String line, JavaLayout layout) {
        if (!line.stripLeading().startsWith("{")) return null;
        var event =
                new TextLogParser("preview", layout).jsonEntry(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (event == null) return null;
        return event.m_timestamp + "  " + event.m_level + "  " + event.m_logger
                + (event.m_threadName == null ? "" : "  [" + event.m_threadName + "]")
                + (event.m_mdc == null ? "" : "  " + event.m_mdc)
                + "  " + event.getMessageBody();
    }

    /** Return the fields of a matched header, or null for a raw line. */
    public String preview(String raw) {
        String line = ContainerLog.previewLine(raw);
        if (paths != null) return previewJson(line, this);
        TextLogParser.Header header = match(line, null, new TextLogParser.StreamDate());
        if (header == null) return null;
        var event = header.builder().setMessage(line, header.bodyOffset()).create();
        DateTimeFormatter date =
                fields.stream().filter(field -> field.date != null).findFirst().orElseThrow().date;
        return date.format(event.m_timestamp.atZone(ZoneId.systemDefault()))
                + "  " + event.m_level + "  " + event.m_logger
                + (event.m_threadName == null ? "" : "  [" + event.m_threadName + "]")
                + (event.m_mdc == null ? "" : "  " + event.m_mdc)
                + "  " + event.getMessageBody();
    }

    TextLogParser.Header match(String line, Instant recorded, TextLogParser.StreamDate dates) {
        if (!line.startsWith(prefix)) return null;
        int offset = prefix.length();
        LocalTime clock = null;
        var builder = new ChainsawLoggingEventBuilder().setTimestamp(recorded);
        try {
            for (Field field : fields) {
                if (field.name.equals("message")) {
                    if (clock != null)
                        builder.setTimestamp(dates.resolve(clock, ZoneId.systemDefault()), TimeOrigin.LOCAL);
                    return new TextLogParser.Header(builder, offset);
                }
                int end;
                if (field.date != null) {
                    var parsed = field.date.parse(line, new java.text.ParsePosition(offset));
                    if (field.option.startsWith("yyyy")) {
                        builder.setTimestamp(
                                LocalDateTime.from(parsed)
                                        .atZone(ZoneId.systemDefault())
                                        .toInstant(),
                                TimeOrigin.LOCAL);
                    } else if (recorded == null) {
                        clock = LocalTime.from(parsed);
                    }
                    end = offset + field.option.replace("'", "").length();
                } else if (field.name.equals("level")) {
                    int first = offset;
                    while (first < line.length() && line.charAt(first) == ' ') first++;
                    end = first;
                    while (end < line.length() && Character.isUpperCase(line.charAt(end))) end++;
                    builder.setLevel(Level.valueOf(line.substring(first, end)));
                    int padding = Math.max(0, Math.abs(field.width) - (end - first));
                    if (first - offset != (field.width > 0 ? padding : 0)) return null;
                    if (field.width < 0) {
                        if (!line.startsWith(" ".repeat(padding), end)) return null;
                        end += padding;
                    }
                } else {
                    char open = offset == 0 ? 0 : line.charAt(offset - 1);
                    char close = field.delimiter.charAt(0);
                    if (field.name.equals("thread")
                            && ((open == '[' && close == ']') || (open == '(' && close == ')'))) {
                        int depth = 1;
                        end = offset;
                        while (end < line.length()) {
                            char ch = line.charAt(end);
                            if (ch == open) depth++;
                            if (ch == close && --depth == 0) break;
                            end++;
                        }
                    } else {
                        end = line.indexOf(field.delimiter, offset);
                    }
                    if (end < 0) return null;
                    String value = line.substring(offset, end);
                    if (field.name.equals("logger")) {
                        if (value.isBlank()) return null;
                        builder.setLogger(value);
                    } else if (field.name.equals("thread")) builder.setThreadName(value);
                    else
                        builder.setContextOrigin(dialect == Dialect.LOGBACK ? "Logback MDC" : "Thread Context map")
                                .addMDCEntry(field.option, value);
                }
                if (!line.startsWith(field.delimiter, end)) return null;
                offset = end + field.delimiter.length();
            }
        } catch (DateTimeException | IllegalArgumentException invalid) {
            return null;
        }
        return null;
    }
}

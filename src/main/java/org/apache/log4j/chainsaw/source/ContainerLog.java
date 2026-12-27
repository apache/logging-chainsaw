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

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;

final class ContainerLog {
    private static final Pattern COLOR = Pattern.compile("\033\\[[0-9;:]*+m");
    private static final Pattern COMPOSE = Pattern.compile("([A-Za-z0-9][A-Za-z0-9_.-]*+) +\\|(?: |$)");
    private static final Pattern FIELD =
            Pattern.compile("([\\w.:-]++)=(\"(?:[^\"\\\\]++|\\\\.)*+\"|[^\\s\"]*+)(?:\\s++|$)");

    private ContainerLog() {}

    static String stripColor(String line) {
        return line.indexOf('\033') < 0 ? line : COLOR.matcher(line).replaceAll("");
    }

    static Matcher composePrefix(String line) {
        if (line.indexOf('|') <= 0) return null;
        var prefix = COMPOSE.matcher(line);
        return prefix.lookingAt() ? prefix : null;
    }

    static String previewLine(String raw) {
        String line = stripColor(raw);
        var prefix = composePrefix(line);
        return prefix == null ? line : line.substring(prefix.end());
    }

    // Require a complete record with both a message and a recognised severity.
    static ChainsawLoggingEventBuilder logfmt(String line, Instant recorded) {
        if (!line.contains("level=") || !(line.contains("msg=") || line.contains("message="))) return null;
        var fields = new HashMap<String, String>();
        var matcher = FIELD.matcher(line);
        int start = 0;
        while (start < line.length()) {
            if (!matcher.region(start, line.length()).lookingAt() || fields.size() >= 256) return null;
            String value = matcher.group(2);
            if (value.startsWith("\"")) value = unquote(value);
            if (fields.put(matcher.group(1), value) != null) return null;
            start = matcher.end();
        }
        String message = fields.remove(fields.containsKey("msg") ? "msg" : "message");
        String severity = fields.remove("level");
        if (message == null || severity == null) return null;
        Level level =
                switch (severity.toLowerCase(Locale.ROOT)) {
                    case "trace" -> Level.TRACE;
                    case "debug" -> Level.DEBUG;
                    case "info" -> Level.INFO;
                    case "warn", "warning" -> Level.WARN;
                    case "error" -> Level.ERROR;
                    case "fatal", "panic" -> Level.FATAL;
                    default -> null;
                };
        if (level == null) return null;
        if (fields.containsKey("time")) {
            try {
                recorded = Instant.parse(fields.remove("time"));
            } catch (DateTimeParseException invalid) {
                return null;
            }
        }
        return new ChainsawLoggingEventBuilder()
                .setMessage(message)
                .setLevel(level)
                .setTimestamp(recorded)
                .setLogger(fields.remove("logger"))
                .setContextOrigin("logfmt")
                .setMDC(fields.isEmpty() ? null : fields);
    }

    private static String unquote(String value) {
        if (value.indexOf('\\') < 0) return value.substring(1, value.length() - 1);
        var text = new StringBuilder();
        for (int i = 1; i < value.length() - 1; i++) {
            char c = value.charAt(i);
            if (c == '\\') {
                c = switch (value.charAt(++i)) {
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case '"', '\\' -> value.charAt(i);
                    default -> {
                        text.append('\\');
                        yield value.charAt(i);
                    }};
            }
            text.append(c);
        }
        return text.toString();
    }
}

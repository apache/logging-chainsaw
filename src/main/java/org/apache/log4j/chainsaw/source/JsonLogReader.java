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

import de.grobmeier.jjson.stream.JsonCursor;
import de.grobmeier.jjson.stream.JsonReadLimits;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Read one JSON Lines object. Validate unused values without building their object trees. */
final class JsonLogReader extends JsonCursor {
    private static final JsonReadLimits LIMITS = new JsonReadLimits(64, Integer.MAX_VALUE, Integer.MAX_VALUE);
    private static final Set<String> FIELDS = Set.of(
            "instant",
            "timeMillis",
            "level",
            "loggerName",
            "message",
            "thread",
            "contextMap",
            "contextStack",
            "ndc",
            "thrown",
            "__REALTIME_TIMESTAMP",
            "__CURSOR",
            "MESSAGE",
            "PRIORITY",
            "UNIT",
            "_SYSTEMD_UNIT",
            "_SYSTEMD_USER_UNIT",
            "USER_UNIT",
            "@timestamp",
            "log.level",
            "log.logger",
            "process.thread.name",
            "error.stack_trace",
            "service.name",
            "trace.id",
            "span.id",
            "transaction.id",
            "log",
            "process",
            "error",
            "service",
            "trace",
            "span",
            "transaction");
    private static final Map<String, Set<String>> CHILDREN = Map.of(
            "instant", Set.of("epochSecond", "nanoOfSecond"),
            "log", Set.of("level", "logger"),
            "process", Set.of("thread"),
            "thread", Set.of("name"),
            "service", Set.of("name"),
            "error", Set.of("stack_trace"),
            "trace", Set.of("id"),
            "span", Set.of("id"),
            "transaction", Set.of("id"));

    private static final Set<String> THROWABLE = Set.of("name", "message", "extendedStackTrace", "cause");
    private static final Set<String> FRAME = Set.of("class", "method", "file", "line");

    private final byte[] input;

    private JsonLogReader(byte[] input) {
        super(input, LIMITS);
        this.input = input;
    }

    static Map<String, Object> read(byte[] line) {
        var reader = new JsonLogReader(line);
        var fields = reader.object(FIELDS, 0);
        reader.finish();
        return fields;
    }

    static Map<String, Object> read(byte[] line, JsonPaths paths) {
        var reader = new JsonLogReader(line);
        var fields = new HashMap<String, Object>();
        reader.collect(paths, fields, 0);
        reader.finish();
        return fields;
    }

    private void collect(JsonPaths paths, Map<String, Object> fields, int depth) {
        checkDepth(depth);
        expect('{');
        if (take('}')) return;
        do {
            var node = paths.child(readString());
            expect(':');
            if (node == null) skipValue(depth + 1);
            else if (node.field() == null) collect(node, fields, depth + 1);
            else {
                if (fields.containsKey(node.field())) throw duplicateMember();
                fields.put(node.field(), value(node.field(), depth + 1));
            }
        } while (take(','));
        expect('}');
    }

    private Map<String, Object> object(Set<String> keys, int depth) {
        checkDepth(depth);
        expect('{');
        var fields = new HashMap<String, Object>();
        if (take('}')) return fields;
        do {
            String key = readString();
            expect(':');
            if (!keys.contains(key)) {
                skipValue(depth + 1);
                continue;
            }
            if (fields.containsKey(key)) throw duplicateMember();
            fields.put(key, value(key, depth + 1));
        } while (take(','));
        expect('}');
        return fields;
    }

    private Object value(String key, int depth) {
        int offset = valueOffset();
        if (offset >= input.length) throw error("Missing value");
        if (input[offset] == '"') return readString();
        if (takeNull()) return null;
        if (key.equals("thrown") || key.equals("cause")) return throwable(depth);
        if (key.equals("extendedStackTrace")) return frames(depth);
        var children = CHILDREN.get(key);
        if (children != null) {
            if (input[offset] == '{') return object(children, depth);
            // A different layout can use an ECS container name for an unrelated scalar.
            skipValue(depth);
            return null;
        }
        if (key.equals("contextMap")) return context();
        if (key.equals("contextStack")) {
            expect('[');
            var stack = new java.util.ArrayList<String>();
            if (!take(']')) {
                do {
                    stack.add(readString());
                } while (take(','));
                expect(']');
            }
            return stack;
        }
        if (key.equals("MESSAGE") && take('[')) return journalBytes();
        return readInteger();
    }

    private String throwable(int depth) {
        var fields = object(THROWABLE, depth);
        if (!(fields.get("name") instanceof String name)) throw error("Missing exception name");
        // Log4j stacktraceAsString already includes the exception header and causes.
        if (fields.get("extendedStackTrace") instanceof String trace && trace.startsWith(name)) return trace;
        var text = new StringBuilder(name);
        if (fields.get("message") != null) text.append(": ").append(fields.get("message"));
        if (fields.get("extendedStackTrace") != null) text.append(fields.get("extendedStackTrace"));
        if (fields.get("cause") != null) text.append("\nCaused by: ").append(fields.get("cause"));
        return text.toString();
    }

    private String frames(int depth) {
        checkDepth(depth);
        expect('[');
        if (take(']')) return "";
        var text = new StringBuilder();
        do {
            var frame = object(FRAME, depth + 1);
            if (!(frame.get("class") instanceof String owner) || !(frame.get("method") instanceof String method)) {
                throw error("Incomplete stack frame");
            }
            text.append("\n\tat ").append(owner).append('.').append(method).append('(');
            if (frame.get("file") instanceof String file) {
                text.append(file);
                if (frame.get("line") instanceof Number line && line.intValue() > 0)
                    text.append(':').append(line);
            } else {
                text.append("Unknown Source");
            }
            text.append(')');
        } while (take(','));
        expect(']');
        return text.toString();
    }

    private Map<String, String> context() {
        expect('{');
        var context = new HashMap<String, String>();
        if (take('}')) return context;
        do {
            String key = readString();
            expect(':');
            if (context.containsKey(key)) throw duplicateMember();
            context.put(key, readStringOrNull());
        } while (take(','));
        expect('}');
        return context;
    }

    // Consume the entire array even for an unavailable message. A resume cursor can follow it.
    private String journalBytes() {
        var bytes = new ByteArrayOutputStream();
        boolean valid = true;
        if (!take(']')) {
            do {
                int start = valueOffset();
                skipValue(2);
                int end = valueOffset();
                while (end > start && input[end - 1] <= ' ') end--;
                int value = 0;
                for (int i = start; i < end && valid; i++) {
                    int digit = input[i] - '0';
                    value = 10 * value + digit;
                    valid = digit >= 0 && digit <= 9 && value <= 255;
                }
                if (valid) bytes.write(value);
            } while (take(','));
            expect(']');
        }
        return valid ? bytes.toString(StandardCharsets.UTF_8) : null;
    }
}

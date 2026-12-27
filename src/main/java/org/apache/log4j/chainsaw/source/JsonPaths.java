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

import java.util.HashMap;
import java.util.Map;

/** Compile dotted object paths once. Only selected leaves enter the event map. */
final class JsonPaths {
    private static final Map<String, String> KEYS = Map.of(
            "time",
            "time",
            "level",
            "level",
            "logger",
            "loggerName",
            "message",
            "message",
            "thread",
            "thread",
            "context",
            "contextMap",
            "exception",
            "thrown");
    private final Map<String, JsonPaths> children = new HashMap<>();
    private String field;

    JsonPaths child(String key) {
        return children.get(key);
    }

    String field() {
        return field;
    }

    static JsonPaths compile(String input) {
        var root = new JsonPaths();
        var seen = new java.util.HashSet<String>();
        for (String item : input.strip().split("\\s+")) {
            int split = item.indexOf('=');
            if (split < 1) throw new IllegalArgumentException("Use field=path pairs separated by spaces.");
            String key = item.substring(0, split);
            if (!KEYS.containsKey(key) || !seen.add(key))
                throw new IllegalArgumentException("Unknown or repeated JSON field.");
            var node = root;
            var parts = item.substring(split + 1).split("\\.", -1);
            if (parts.length > 32) throw new IllegalArgumentException("Use at most 32 path components.");
            for (String part : parts) {
                if (part.isEmpty() || part.contains("=") || node.field != null)
                    throw new IllegalArgumentException("Check for empty or overlapping JSON paths.");
                node = node.children.computeIfAbsent(part, ignored -> new JsonPaths());
            }
            if (node.field != null || !node.children.isEmpty())
                throw new IllegalArgumentException("Use distinct JSON paths.");
            node.field = KEYS.get(key);
        }
        if (!seen.containsAll(java.util.List.of("time", "level", "logger", "message")))
            throw new IllegalArgumentException("Map time, level, logger and message.");
        return root;
    }
}

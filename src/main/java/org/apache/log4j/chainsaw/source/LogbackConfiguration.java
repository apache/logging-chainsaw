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

import static org.apache.log4j.chainsaw.source.JavaLayoutConfiguration.children;

import java.io.IOException;
import java.util.*;
import org.apache.log4j.chainsaw.source.JavaLayoutConfiguration.Output;
import org.w3c.dom.Element;

final class LogbackConfiguration {
    private final List<Output> outputs;
    private final Map<String, String> properties = new HashMap<>();

    LogbackConfiguration(List<Output> outputs) {
        this.outputs = outputs;
    }

    void read(Element parent, String profile) throws IOException {
        Map<String, String> saved = new HashMap<>();
        for (var item : children(parent)) {
            switch (item.getTagName()) {
                case "property", "variable" -> {
                    String name = item.getAttribute("name");
                    if (item.hasAttribute("file") || item.hasAttribute("resource") || item.hasAttribute("url")) {
                        skipped(profile, "External property source disabled");
                    } else if (!name.isEmpty() && item.hasAttribute("value")) {
                        if (!saved.containsKey(name)) saved.put(name, properties.get(name));
                        properties.put(name, item.getAttribute("value"));
                    }
                }
                case "include" -> skipped(profile, "External include disabled");
                case "springProperty" -> skipped(profile, "Spring lookup disabled");
                case "conversionRule" -> skipped(profile, "Custom converter disabled");
                case "springProfile" -> read(item, profileName(profile, item));
                case "appender" -> appender(item, profile);
                default -> {}
            }
        }
        saved.forEach((key, value) -> {
            if (value == null) properties.remove(key);
            else properties.put(key, value);
        });
    }

    private void appender(Element item, String profile) throws IOException {
        String type =
                switch (item.getAttribute("class")) {
                    case "ch.qos.logback.core.ConsoleAppender" -> "Console";
                    case "ch.qos.logback.core.FileAppender" -> "File";
                    case "ch.qos.logback.core.rolling.RollingFileAppender" -> "RollingFile";
                    default -> "Unknown";
                };
        String name = item.getAttribute("name");
        var encoder = child(item, "encoder");
        if (type.equals("Unknown")) {
            output(name, type, profile, "", "Unsupported appender");
        } else if (encoder == null
                || (encoder.hasAttribute("class")
                        && !encoder.getAttribute("class")
                                .equals("ch.qos.logback.classic.encoder.PatternLayoutEncoder"))) {
            output(name, type, profile, "", "Unsupported encoder");
        } else {
            patterns(encoder, name, type, profile);
        }
    }

    private static String profileName(String parent, Element element) {
        String name = element.getAttribute("name");
        if (name.length() > 100 || name.isBlank() || name.contains("${")) name = "unknown";
        return parent.isEmpty() ? name : parent + " / " + name;
    }

    private void patterns(Element parent, String name, String type, String profile) throws IOException {
        boolean found = false;
        for (var item : children(parent)) {
            if (item.getTagName().equals("springProfile")) {
                patterns(item, name, type, profileName(profile, item));
                found = true;
            } else if (item.getTagName().equals("pattern")) {
                var result =
                        JavaLayoutConfiguration.resolve(item.getTextContent().strip(), properties);
                String problem = result.problem();
                if (problem.isEmpty()) {
                    try {
                        JavaLayout.compile(JavaLayout.Dialect.LOGBACK, result.pattern());
                    } catch (IllegalArgumentException invalid) {
                        problem = invalid.getMessage();
                    }
                }
                output(name, type, profile, result.pattern(), problem);
                found = true;
            }
        }
        if (!found) output(name, type, profile, "", "Missing pattern");
    }

    private void output(String name, String type, String profile, String pattern, String problem) throws IOException {
        outputs.add(new Output(
                JavaLayoutConfiguration.outputName(name, outputs.size()),
                type,
                problem.isEmpty() ? "PatternLayoutEncoder" : "Logback",
                pattern,
                problem,
                JavaLayout.Dialect.LOGBACK,
                profile));
    }

    private void skipped(String profile, String reason) throws IOException {
        String name = JavaLayoutConfiguration.outputName("Skipped", outputs.size());
        outputs.add(new Output(name, "Logback", "Configuration", "", reason, JavaLayout.Dialect.LOGBACK, profile));
    }

    private static Element child(Element parent, String tag) {
        return children(parent).stream()
                .filter(e -> tag.equals(e.getTagName()))
                .findFirst()
                .orElse(null);
    }
}

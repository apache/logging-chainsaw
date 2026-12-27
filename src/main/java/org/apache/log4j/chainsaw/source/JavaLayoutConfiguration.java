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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Reads layout metadata only. Never pass the selected file to a logging framework. */
public final class JavaLayoutConfiguration {
    private static final int LIMIT = 1024 * 1024;
    private static final Set<String> TYPES = Set.of("Console", "File", "RollingFile");
    private static final Set<String> LAYOUTS = Set.of("PatternLayout", "JsonLayout", "JsonTemplateLayout");
    private final Map<String, String> properties = new HashMap<>();
    private final List<Output> outputs = new ArrayList<>();

    private JavaLayoutConfiguration() {}

    public record Output(
            String name,
            String type,
            String layout,
            String pattern,
            String problem,
            JavaLayout.Dialect dialect,
            String profile) {
        public Output(String name, String type, String layout, String pattern, String problem) {
            this(name, type, layout, pattern, problem, JavaLayout.Dialect.LOG4J2, "");
        }

        public boolean notice() {
            return layout.equals("Configuration");
        }

        public boolean json() {
            return layout.equals("JsonLayout") || layout.equals("JsonTemplateLayout");
        }

        @Override
        public String toString() {
            return name + (profile.isEmpty() ? "" : " [" + profile + "]") + " · " + type + " · " + layout
                    + (problem.isEmpty() ? "" : " · " + problem);
        }
    }

    public static List<Output> read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("Select a regular configuration file.");
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            bytes = input.readNBytes(LIMIT + 1);
        }
        if (bytes.length > LIMIT) throw new IOException("Select a configuration file up to 1 MiB.");
        var reader = new JavaLayoutConfiguration();
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".xml")) reader.xml(bytes);
        else if (name.endsWith(".properties")) reader.properties(bytes);
        else throw new IOException("Select an XML or properties file.");
        return List.copyOf(reader.outputs);
    }

    static List<Element> children(Element parent) {
        List<Element> result = new ArrayList<>();
        for (var node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) result.add(element);
        }
        return result;
    }

    private void xml(byte[] bytes) throws IOException {
        Element root;
        try {
            var factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setAttribute("jdk.xml.maxElementDepth", "64");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            root = builder.parse(new ByteArrayInputStream(bytes)).getDocumentElement();
        } catch (ParserConfigurationException | SAXException | IllegalArgumentException invalid) {
            throw new IOException("Invalid XML. DTDs are disabled.");
        }
        if (root.getTagName().equals("configuration")) {
            new LogbackConfiguration(outputs).read(root, "");
            return;
        }
        if (!root.getTagName().equals("Configuration")) throw new IOException("Expected Log4j 2 or Logback XML.");
        for (var section : children(root)) {
            if (!section.getTagName().equals("Properties")) continue;
            for (var item : children(section)) {
                if (item.getTagName().equals("Property") && children(item).isEmpty()) {
                    properties.put(
                            item.getAttribute("name"),
                            item.hasAttribute("value")
                                    ? item.getAttribute("value")
                                    : item.getTextContent().strip());
                }
            }
        }
        for (var section : children(root)) {
            if (!section.getTagName().equals("Appenders")) continue;
            for (var appender : children(section)) {
                if (!TYPES.contains(appender.getTagName())) continue;
                var layout = children(appender).stream()
                        .filter(e -> LAYOUTS.contains(e.getTagName()))
                        .findFirst()
                        .orElse(null);
                add(
                        appender.getAttribute("name"),
                        appender.getTagName(),
                        layout == null ? "" : layout.getTagName(),
                        layout == null ? "" : patternOf(layout));
            }
        }
    }

    private static String patternOf(Element layout) {
        if (layout.hasAttribute("pattern")) return layout.getAttribute("pattern");
        for (var item : children(layout)) {
            if (item.getTagName().equals("Pattern") && children(item).isEmpty()) return item.getTextContent();
        }
        return "";
    }

    private void properties(byte[] bytes) throws IOException {
        Properties data = new Properties();
        try {
            data.load(new StringReader(new String(bytes, StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid properties file.");
        }
        var prefixes = new TreeSet<String>();
        for (String key : data.stringPropertyNames()) {
            if (key.startsWith("property.")) properties.put(key.substring(9), data.getProperty(key));
            if (key.startsWith("appender.") && key.endsWith(".type")) {
                int separator = key.indexOf('.', "appender.".length());
                if (separator > "appender.".length() && key.substring(separator).equals(".type"))
                    prefixes.add(key.substring(0, separator + 1));
            }
        }
        for (String prefix : prefixes) {
            String type = data.getProperty(prefix + "type");
            if (TYPES.contains(type))
                add(
                        data.getProperty(prefix + "name", prefix.substring(9, prefix.length() - 1)),
                        type,
                        data.getProperty(prefix + "layout.type", ""),
                        data.getProperty(prefix + "layout.pattern", ""));
        }
    }

    static String outputName(String name, int count) throws IOException {
        if (count >= 256) throw new IOException("Use at most 256 outputs.");
        return name.matches("[a-zA-Z0-9._ -]{1,80}") ? name : "Output " + (count + 1);
    }

    private void add(String name, String type, String layout, String pattern) throws IOException {
        name = outputName(name, outputs.size());
        String problem = "";
        String resolved = "";
        if (!LAYOUTS.contains(layout)) {
            layout = "Unknown layout";
            problem = "Unsupported layout";
        } else if (layout.equals("PatternLayout")) {
            var result = resolve(pattern, properties);
            resolved = result.pattern();
            problem = result.problem();
        }
        outputs.add(new Output(name, type, layout, resolved, problem));
    }

    private static boolean sensitive(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("password")
                || lower.contains("passwd")
                || lower.contains("secret")
                || lower.contains("token")
                || lower.contains("credential")
                || lower.contains("apikey")
                || lower.contains("api_key")
                || lower.contains("api-key")
                || lower.contains("authorization")
                || lower.contains("bearer ")
                || lower.contains("://")
                || lower.equals("key");
    }

    record Resolution(String pattern, String problem) {}

    static Resolution resolve(String pattern, Map<String, String> properties) {
        for (int step = 0; step <= 32 && pattern.length() <= 1024; step++) {
            int start = pattern.indexOf("${");
            if (start < 0) {
                if (pattern.isBlank()) return new Resolution("", "Missing pattern");
                if (sensitive(pattern)) return new Resolution("", "Potentially sensitive pattern");
                return new Resolution(pattern, "");
            }
            int end = pattern.indexOf('}', start);
            if (end < 0 || (start > 0 && pattern.charAt(start - 1) == '$'))
                return new Resolution("", "Unsupported substitution");
            String key = pattern.substring(start + 2, end);
            if (!key.matches("[a-zA-Z0-9._-]{1,80}") || sensitive(key))
                return new Resolution("", "External or sensitive lookup disabled");
            String value = properties.get(key);
            if (value == null) return new Resolution("", "Unresolved property " + key);
            if (value.length() > 1024) break;
            pattern = pattern.substring(0, start) + value + pattern.substring(end + 1);
        }
        return new Resolution("", "Property cycle or expansion limit");
    }
}

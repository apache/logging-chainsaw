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
package org.apache.log4j.chainsaw.file;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Offline descriptions only. Remote targets are names in the local bookmark library. */
final class Investigation {
    enum Kind {
        FILE,
        SSH,
        DOCKER,
        KUBERNETES,
        GITHUB
    }

    record Highlight(String expression, int background, int foreground) {}

    record View(
            Kind kind,
            String target,
            boolean follow,
            String refine,
            String find,
            boolean details,
            boolean loggers,
            String position,
            String dialect,
            String pattern,
            List<Highlight> highlights,
            Map<String, String> columns) {
        View {
            if (kind == Kind.FILE) {
                Path path = Path.of(target);
                if (!path.isAbsolute()
                        || path.getFileName() == null
                        || !path.equals(path.normalize())
                        || target.startsWith("//")
                        || target.startsWith("\\\\")
                        || target.chars().anyMatch(Character::isISOControl)) {
                    throw new IllegalArgumentException("Choose a local file with an unambiguous absolute path.");
                }
            } else JournalBookmark.validateName(target);
            highlights = List.copyOf(highlights);
            columns = Map.copyOf(columns);
            if (!List.of("AUTO", "BELOW", "RIGHT").contains(position)
                    || !columns.values().stream().allMatch(List.of("Auto", "Show", "Hide")::contains))
                throw new IllegalArgumentException("Invalid investigation layout.");
        }

        void write(Properties fields, String prefix) {
            fields.setProperty(prefix + "kind", kind.name());
            fields.setProperty(prefix + "target", target);
            fields.setProperty(prefix + "follow", Boolean.toString(follow));
            fields.setProperty(prefix + "refine", refine);
            fields.setProperty(prefix + "find", find);
            fields.setProperty(prefix + "details", Boolean.toString(details));
            fields.setProperty(prefix + "loggers", Boolean.toString(loggers));
            fields.setProperty(prefix + "position", position);
            fields.setProperty(prefix + "dialect", dialect);
            fields.setProperty(prefix + "pattern", pattern);
            fields.setProperty(prefix + "columns", String.join(",", new java.util.TreeSet<>(columns.keySet())));
            columns.forEach((column, mode) -> fields.setProperty(prefix + "column." + column, mode));
            fields.setProperty(prefix + "colors", Integer.toString(highlights.size()));
            int index = 0;
            for (var rule : highlights) {
                String key = prefix + "color." + index++ + ".";
                fields.setProperty(key + "expression", rule.expression());
                fields.setProperty(key + "background", Integer.toString(rule.background()));
                fields.setProperty(key + "foreground", Integer.toString(rule.foreground()));
            }
        }

        static View read(Properties fields, String prefix) {
            for (String key : List.of("refine", "find", "dialect", "pattern", "columns")) {
                if (!fields.containsKey(prefix + key)) throw new IllegalArgumentException();
            }
            for (String key : List.of("follow", "details", "loggers")) {
                if (!List.of("true", "false").contains(fields.getProperty(prefix + key)))
                    throw new IllegalArgumentException();
            }
            var colors = new ArrayList<Highlight>();
            int count = Integer.parseInt(fields.getProperty(prefix + "colors"));
            if (count < 0) throw new IllegalArgumentException();
            for (int i = 0; i < count; i++) {
                String key = prefix + "color." + i + ".";
                colors.add(new Highlight(
                        java.util.Objects.requireNonNull(fields.getProperty(key + "expression")),
                        Integer.parseInt(fields.getProperty(key + "background")),
                        Integer.parseInt(fields.getProperty(key + "foreground"))));
            }
            var columns = new HashMap<String, String>();
            String columnPrefix = prefix + "column.";
            for (String name : fields.getProperty(prefix + "columns").split(",")) {
                if (!name.isEmpty()) columns.put(name, fields.getProperty(columnPrefix + name));
            }
            return new View(
                    Kind.valueOf(fields.getProperty(prefix + "kind")),
                    fields.getProperty(prefix + "target"),
                    Boolean.parseBoolean(fields.getProperty(prefix + "follow")),
                    fields.getProperty(prefix + "refine"),
                    fields.getProperty(prefix + "find"),
                    Boolean.parseBoolean(fields.getProperty(prefix + "details")),
                    Boolean.parseBoolean(fields.getProperty(prefix + "loggers")),
                    fields.getProperty(prefix + "position"),
                    fields.getProperty(prefix + "dialect"),
                    fields.getProperty(prefix + "pattern"),
                    colors,
                    columns);
        }
    }

    private final Path directory;

    Investigation(Path root) {
        directory = root.resolve("investigations");
    }

    private Path file(String name) {
        if (!name.matches("[a-zA-Z0-9][a-zA-Z0-9 _-]{0,63}"))
            throw new IllegalArgumentException(
                    "Use 1 to 64 letters, numbers, spaces, underscores or hyphens. Start with a letter or number.");
        return directory.resolve(name + ".properties");
    }

    List<String> names() throws IOException {
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".properties"))
                    .map(n -> n.substring(0, n.length() - ".properties".length()))
                    .sorted()
                    .toList();
        }
    }

    void save(String name, List<View> views) throws IOException {
        var path = file(name);
        if (views.isEmpty()) throw new IllegalArgumentException("Open a file or a saved bookmark first.");
        var fields = new Properties();
        fields.setProperty("sources", Integer.toString(views.size()));
        for (int i = 0; i < views.size(); i++) views.get(i).write(fields, i + ".");
        Files.createDirectories(directory);
        var tmp = Files.createTempFile(directory, "investigation-", ".tmp");
        try {
            try (var out = Files.newOutputStream(tmp)) {
                fields.store(out, "Chainsaw investigation");
            }
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    List<View> load(String name) throws IOException {
        var fields = new Properties();
        try (var in = Files.newInputStream(file(name))) {
            fields.load(in);
        }
        try {
            int count = Integer.parseInt(fields.getProperty("sources"));
            if (count < 1) throw new IllegalArgumentException();
            var views = new ArrayList<View>();
            for (int i = 0; i < count; i++) views.add(View.read(fields, i + "."));
            return List.copyOf(views);
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new IOException("Cannot read the saved investigation.", ex);
        }
    }
}

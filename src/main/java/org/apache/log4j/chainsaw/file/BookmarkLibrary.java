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
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

final class BookmarkLibrary {
    private final Path root;

    BookmarkLibrary(Path root) {
        this.root = root;
    }

    static final class Entry {
        final Path record;
        final String name;
        String folder = "";
        boolean favourite;
        String type = "Unavailable";
        String target = "";
        JournalBookmark journal;
        DockerBookmark docker;
        Kubernetes.Selection kubernetes;
        CloudWatchLogs.Target cloudWatch;

        boolean available() {
            return file != null || journal != null || docker != null || kubernetes != null || cloudWatch != null;
        }

        Path file;
        boolean follow;

        Entry(Path record) {
            this.record = record;
            String filename = record.getFileName().toString();
            name = filename.substring(0, filename.length() - ".properties".length());
        }

        boolean matches(String query) {
            return (name + " " + type + " " + target + " " + folder)
                    .toLowerCase(Locale.ROOT)
                    .contains(query.strip().toLowerCase(Locale.ROOT));
        }

        void load(String directory) throws IOException {
            var fields = read(record);
            folder = fields.getProperty("folder", "");
            favourite = Boolean.parseBoolean(fields.getProperty("favourite"));
            Path parent = record.getParent();
            if (directory.equals("journals")) {
                journal = JournalBookmark.load(parent, name);
                type = "SSH";
                target = journal.host + " · "
                        + (journal.path != null ? journal.path : (journal.user ? "User · " : "") + journal.units);
            } else if (directory.equals("kubernetes")) {
                var context = fields.getProperty("context");
                var namespace = fields.getProperty("namespace");
                if (fields.containsKey("selector")) {
                    kubernetes = new Kubernetes.ByLabel(
                            context, namespace, fields.getProperty("selector"), fields.getProperty("container"));
                } else if (fields.containsKey("count")) {
                    int count = Integer.parseInt(fields.getProperty("count"));
                    if (count < 2 || count > Kubernetes.LIMIT)
                        throw new IllegalArgumentException("Invalid container count.");
                    var targets = new ArrayList<Kubernetes.Target>();
                    for (int i = 0; i < count; i++)
                        targets.add(new Kubernetes.Target(
                                context,
                                namespace,
                                fields.getProperty("pod." + i),
                                fields.getProperty("container." + i)));
                    kubernetes = new Kubernetes.Group(targets);
                } else
                    kubernetes = new Kubernetes.Target(
                            context, namespace, fields.getProperty("pod"), fields.getProperty("container"));
                type = "Kubernetes";
                target = kubernetes.label();
                follow = true;
            } else if (directory.equals("aws")) {
                cloudWatch = new CloudWatchLogs.Target(
                        fields.getProperty("region"), fields.getProperty("group"), fields.getProperty("stream"));
                type = "AWS";
                target = cloudWatch.label();
                follow = true;
            } else if (directory.equals("docker")) {
                docker = DockerBookmark.load(parent, name);
                type = "Docker";
                target =
                        docker.context + " · " + (docker.project.isEmpty() ? "" : docker.project + "/") + docker.target;
                follow = docker.follow;
            } else {
                Path path = Path.of(fields.getProperty("file", ""));
                if (!path.isAbsolute()) throw new IOException("Missing file path");
                file = path;
                type = "File";
                follow = Boolean.parseBoolean(fields.getProperty("follow"));
                target = file.toString();
            }
        }
    }

    List<Entry> entries() {
        var entries = new ArrayList<Entry>();
        for (String directory : List.of("journals", "docker", "files", "kubernetes", "aws")) {
            var records = root.resolve(directory).toFile().listFiles((dir, name) -> name.endsWith(".properties"));
            if (records == null) continue;
            for (var record : records) {
                if (!record.isFile()) continue;
                var entry = new Entry(record.toPath());
                try {
                    entry.load(directory);
                } catch (IllegalArgumentException | IOException invalid) {
                    entry.target = "Cannot read " + directory + "/" + record.getName();
                }
                entries.add(entry);
            }
        }
        entries.sort(Comparator.comparing((Entry e) -> !e.favourite)
                .thenComparing(e -> e.name, String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    private static Properties read(Path record) throws IOException {
        var fields = new Properties();
        try (var in = Files.newInputStream(record)) {
            fields.load(in);
        }
        return fields;
    }

    void addKubernetes(String name, Kubernetes.Selection selection) throws IOException {
        JournalBookmark.validateName(name);
        var directory = Files.createDirectories(root.resolve("kubernetes"));
        var fields = new Properties();
        if (selection instanceof Kubernetes.ByLabel label) {
            fields.setProperty("context", label.context());
            fields.setProperty("namespace", label.namespace());
            fields.setProperty("selector", label.selector());
            fields.setProperty("container", label.container());
        } else {
            var targets = selection instanceof Kubernetes.Group group
                    ? group.targets()
                    : List.of((Kubernetes.Target) selection);
            fields.setProperty("context", targets.getFirst().context());
            fields.setProperty("namespace", targets.getFirst().namespace());
            if (targets.size() > 1) fields.setProperty("count", String.valueOf(targets.size()));
            for (int i = 0; i < targets.size(); i++) {
                String suffix = targets.size() == 1 ? "" : "." + i;
                fields.setProperty("pod" + suffix, targets.get(i).pod());
                fields.setProperty("container" + suffix, targets.get(i).container());
            }
        }
        try (var out = Files.newOutputStream(directory.resolve(name + ".properties"), StandardOpenOption.CREATE_NEW)) {
            fields.store(out, "Chainsaw Kubernetes");
        }
    }

    void addCloudWatch(String name, CloudWatchLogs.Target query) throws IOException {
        JournalBookmark.validateName(name);
        var directory = Files.createDirectories(root.resolve("aws"));
        var fields = new Properties();
        fields.setProperty("region", query.region());
        fields.setProperty("group", query.group());
        fields.setProperty("stream", query.stream());
        try (var out = Files.newOutputStream(directory.resolve(name + ".properties"), StandardOpenOption.CREATE_NEW)) {
            fields.store(out, "Chainsaw AWS CloudWatch log stream");
        }
    }

    void addFile(String name, Path file, boolean follow) throws IOException {
        JournalBookmark.validateName(name);
        var directory = Files.createDirectories(root.resolve("files"));
        var fields = new Properties();
        fields.setProperty("file", file.toAbsolutePath().toString());
        fields.setProperty("follow", Boolean.toString(follow));
        try (var out = Files.newOutputStream(directory.resolve(name + ".properties"), StandardOpenOption.CREATE_NEW)) {
            fields.store(out, "Chainsaw file");
        }
    }

    List<RemoteHost> hosts() {
        return entries().stream()
                .filter(e -> e.journal != null)
                .map(e -> new RemoteHost(e.journal.host, e.journal.identity))
                .distinct()
                .toList();
    }

    void editSsh(Entry entry, JournalBookmark updated) throws IOException {
        if (entry.journal == null || !entry.name.equals(updated.name))
            throw new IllegalArgumentException("Select the original SSH bookmark.");
        var fields = read(entry.record);
        updated.writeFields(fields);
        replace(entry, fields);
    }

    void update(Entry entry, String folder, boolean favourite) throws IOException {
        var fields = read(entry.record);
        fields.setProperty("folder", folder.strip());
        fields.setProperty("favourite", Boolean.toString(favourite));
        replace(entry, fields);
    }

    private void replace(Entry entry, Properties fields) throws IOException {
        Path temp = Files.createTempFile(entry.record.getParent(), "bookmark", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) {
                fields.store(out, "Chainsaw bookmark");
            }
            Files.move(temp, entry.record, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void remove(Entry entry) throws IOException {
        Files.delete(entry.record);
    }
}

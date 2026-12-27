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
package org.apache.log4j.chainsaw.prefs;

import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Local files only. Reading the list never checks a disk or connects to a source. */
public final class MRUFileList {
    private static final int LIMIT = 5;
    private final Settings settings;
    private final List<Entry> files = new ArrayList<>();
    private final List<Runnable> listeners = new ArrayList<>();

    public record Entry(File file, boolean follow) {}

    public MRUFileList(Settings settings) {
        this.settings = settings;
        for (int i = 0; i < LIMIT; i++) {
            String key = "recent.file." + i;
            String value = settings.getString(key);
            if (value == null) continue;
            try {
                URI uri = URI.create(value);
                if (!"file".equals(uri.getScheme()) || uri.getAuthority() != null || uri.isOpaque()) continue;
                Path path = Path.of(uri);
                if (!path.isAbsolute() || !path.equals(path.normalize()) || path.getFileName() == null) continue;
                files.add(new Entry(path.toFile(), Boolean.parseBoolean(settings.getString(key + ".follow", "true"))));
            } catch (IllegalArgumentException invalid) {
                // Ignore invalid or non-file URIs from an older profile.
            }
        }
    }

    public List<Entry> entries() {
        return List.copyOf(files);
    }

    public void onChange(Runnable listener) {
        listeners.add(listener);
    }

    public void removeChangeListener(Runnable listener) {
        listeners.remove(listener);
    }

    public void opened(File file, boolean follow) {
        File path = file.toPath().toAbsolutePath().normalize().toFile();
        files.removeIf(entry -> entry.file().equals(path));
        files.addFirst(new Entry(path, follow));
        if (files.size() > LIMIT) files.removeLast();
        save();
    }

    public void clear() {
        files.clear();
        save();
    }

    private void save() {
        for (int i = 0; i < LIMIT; i++) {
            String key = "recent.file." + i;
            if (i < files.size()) {
                Entry entry = files.get(i);
                // The settings file uses commas as list separators.
                settings.setProperty(
                        key, entry.file().toPath().toUri().toASCIIString().replace(",", "%2C"));
                settings.setProperty(key + ".follow", entry.follow());
            } else {
                settings.clearProperty(key);
                settings.clearProperty(key + ".follow");
            }
        }
        listeners.forEach(Runnable::run);
    }
}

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
import java.nio.file.*;
import java.util.*;

final class SshHostStore {
    private final Path directory;

    SshHostStore(Path settings) {
        directory = settings.resolve("ssh-hosts");
    }

    private Path file(String name) {
        if (!name.matches("[a-zA-Z0-9][a-zA-Z0-9 _.@-]{0,63}"))
            throw new IllegalArgumentException(
                    "Enter a host name of up to 64 characters. Start with a letter or number.");
        return directory.resolve(name + ".properties");
    }

    Map<String, RemoteHost> load() {
        var hosts = new TreeMap<String, RemoteHost>();
        var records = directory.toFile().listFiles((dir, name) -> name.endsWith(".properties"));
        if (records == null) return hosts;
        for (var record : records) {
            String name = record.getName().substring(0, record.getName().length() - ".properties".length());
            try {
                var path = file(name);
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                var fields = new Properties();
                try (var in = Files.newInputStream(path)) {
                    fields.load(in);
                }
                String key = fields.getProperty("identity");
                Path identity = key == null ? null : Path.of(key);
                if (identity != null && (!identity.isAbsolute() || !identity.equals(identity.normalize()))) continue;
                hosts.put(name, new RemoteHost(fields.getProperty("host", ""), identity));
            } catch (IOException | IllegalArgumentException invalid) {
                // A broken profile must not prevent access to other hosts.
            }
        }
        return hosts;
    }

    void save(String name, RemoteHost remote, boolean replace) throws IOException {
        var target = file(name);
        var fields = new Properties();
        fields.setProperty("host", remote.host());
        if (remote.identity() != null)
            fields.setProperty("identity", remote.identity().toString());
        var temp = Files.createTempFile(Files.createDirectories(directory), "host", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) {
                fields.store(out, "Chainsaw SSH host");
            }
            if (replace) Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            else Files.move(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void remove(String name) throws IOException {
        Files.delete(file(name));
    }
}

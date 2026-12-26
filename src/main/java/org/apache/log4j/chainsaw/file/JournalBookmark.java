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
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;
import org.apache.log4j.chainsaw.source.TextLogSource;

final class JournalBookmark {
    final String name;
    final String host;
    final String units;
    final Path identity;
    final boolean sudo;
    final String path;
    final boolean user;

    JournalBookmark(String name, String host, String units, String identity, boolean sudo) {
        this(name, host, units, identity, sudo, null, false);
    }

    static JournalBookmark file(String name, String host, String path, String identity) {
        return new JournalBookmark(name, host, "", identity, false, path, false);
    }

    static JournalBookmark userService(String name, String host, String unit, String identity) {
        return new JournalBookmark(name, host, unit, identity, false, null, true);
    }

    private JournalBookmark(
            String name, String host, String units, String identity, boolean sudo, String path, boolean user) {
        validateName(name);
        TextLogSource.validateSshHost(host);
        this.path = path;
        this.user = user;
        if (path != null) {
            RemoteHost.tail(path);
            this.units = "";
        } else if (user) {
            RemoteHost.journal(true, units);
            this.units = units;
        } else {
            this.units = validatedUnits(units);
        }
        this.identity = identity.isEmpty() ? null : Path.of(identity);
        if (this.identity != null
                && (!this.identity.isAbsolute() || !this.identity.equals(this.identity.normalize()))) {
            throw new IllegalArgumentException("Select an SSH identity file or leave the field empty.");
        }
        this.name = name;
        this.host = host;
        this.sudo = sudo;
    }

    static void validateName(String name) {
        if (!name.matches("[a-zA-Z0-9][a-zA-Z0-9 _-]{0,63}")) {
            throw new IllegalArgumentException(
                    "Use a short bookmark name with letters, numbers, spaces, underscores or hyphens.");
        }
    }

    String command() {
        if (path != null) return RemoteHost.tail(path);
        if (user) return RemoteHost.journal(true, units);
        return systemCommand(units, sudo);
    }

    private static String validatedUnits(String units) {
        String[] names = units.trim().split("[, ]+");
        for (String unit : names) {
            if (!unit.matches("[a-zA-Z0-9_][a-zA-Z0-9_.@-]*")) {
                throw new IllegalArgumentException("Enter systemd unit names separated by commas or spaces.");
            }
        }
        return String.join(" ", names);
    }

    static String systemCommand(String units, boolean sudo) {
        return (sudo ? "sudo -n " : "") + "journalctl --no-pager -f -n 100 -o json"
                + " --output-fields=MESSAGE,PRIORITY,UNIT,_SYSTEMD_UNIT -u "
                + validatedUnits(units).replace(" ", " -u ");
    }

    void writeFields(Properties fields) {
        if (path == null) fields.remove("path");
        else fields.setProperty("path", path);
        fields.setProperty("userService", Boolean.toString(user));
        fields.setProperty("host", host);
        fields.setProperty("units", units);
        fields.setProperty("identity", identity == null ? "" : identity.toString());
        fields.setProperty("sudo", Boolean.toString(sudo));
    }

    void save(Path directory) throws IOException {
        Files.createDirectories(directory);
        Properties fields = new Properties();
        writeFields(fields);
        try (OutputStream out =
                Files.newOutputStream(directory.resolve(name + ".properties"), StandardOpenOption.CREATE_NEW)) {
            fields.store(out, "Chainsaw journal");
        }
    }

    static JournalBookmark load(Path directory, String name) throws IOException {
        validateName(name);
        Properties fields = new Properties();
        try (InputStream in = Files.newInputStream(directory.resolve(name + ".properties"))) {
            fields.load(in);
        }
        if (fields.containsKey("path"))
            return file(
                    name,
                    fields.getProperty("host", ""),
                    fields.getProperty("path"),
                    fields.getProperty("identity", ""));
        if (Boolean.parseBoolean(fields.getProperty("userService")))
            return userService(
                    name,
                    fields.getProperty("host", ""),
                    fields.getProperty("units", ""),
                    fields.getProperty("identity", ""));
        return new JournalBookmark(
                name,
                fields.getProperty("host", ""),
                fields.getProperty("units", ""),
                fields.getProperty("identity", ""),
                Boolean.parseBoolean(fields.getProperty("sudo")));
    }

    void remove(Path directory) throws IOException {
        Files.delete(directory.resolve(name + ".properties"));
    }
}

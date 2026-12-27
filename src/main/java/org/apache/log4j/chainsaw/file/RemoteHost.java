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

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.log4j.chainsaw.source.TextLogSource;

record RemoteHost(String host, Path identity) {
    private static final Pattern UNIT = Pattern.compile("[a-zA-Z0-9_@.:\\\\-]+\\.service");

    RemoteHost {
        TextLogSource.validateSshHost(host);
    }

    static RemoteHost fromEndpoint(String endpoint) {
        if (!endpoint.startsWith("ssh://")) return null;
        try {
            return new RemoteHost(endpoint.substring(6), null);
        } catch (IllegalArgumentException unsupported) {
            // Never silently discard a custom port or socket path.
            return null;
        }
    }

    ProcessBuilder command(String cmd) {
        var builder = TextLogSource.sshCommand(host, cmd, identity);
        builder.command().addAll(1, List.of("-o", "ControlMaster=no", "-o", "ControlPath=none"));
        return builder;
    }

    static String quote(String text) {
        return "'" + text.replace("'", "'\\''") + "'";
    }

    static String tail(String path) {
        if (!path.startsWith("/") || path.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter an absolute file path on the remote host.");
        }
        return "tail -n 250 -F -- " + quote(path);
    }

    static String journal(boolean user, String unit) {
        if (!UNIT.matcher(unit).matches()) throw new IllegalArgumentException("Select a running service.");
        if (!user && unit.matches("[a-zA-Z0-9_][a-zA-Z0-9_.@-]*")) return JournalBookmark.systemCommand(unit, false);
        return "journalctl " + (user ? "--user " : "") + "-u " + quote(unit) + " -n 100 -f -o json --no-pager";
    }

    static List<String> units(String[] rows) {
        return Arrays.stream(rows)
                .map(line -> line.strip().split("\\s+", 2)[0])
                .filter(name -> UNIT.matcher(name).matches())
                .distinct()
                .sorted()
                .toList();
    }

    List<String> services(boolean user) throws java.io.IOException, InterruptedException {
        String cmd = "systemctl " + (user ? "--user " : "")
                + "list-units --type=service --state=running --no-legend --no-pager --plain --full";
        return units(SourceDiscovery.list(command(cmd), "Cannot list services. Check systemd and the account."));
    }
}

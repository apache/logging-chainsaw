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

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InvestigationTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void reopensOfflineWithOnlyAnAliasForTheRemoteBookmark() throws Exception {
        var root = home.getRoot().toPath();
        new JournalBookmark("Orders", "staging", "api.service", "/private/key", false).save(root.resolve("journals"));
        var local = new Investigation.View(
                Investigation.Kind.FILE,
                root.resolve("checkout.log").toString(),
                true,
                "LEVEL >= WARN",
                "MSG ~= 'timeout'",
                true,
                false,
                "RIGHT",
                "",
                "",
                List.of(),
                java.util.Map.of());
        var remote = new Investigation.View(
                Investigation.Kind.SSH,
                "Orders",
                true,
                "",
                "",
                false,
                true,
                "AUTO",
                "",
                "",
                List.of(),
                java.util.Map.of());
        var store = new Investigation(root);
        store.save("Checkout", List.of(local, remote));
        var restarted = new Investigation(root);
        assertEquals(List.of("Checkout"), restarted.names());
        assertEquals(List.of(local, remote), restarted.load("Checkout"));
        String saved = Files.readString(root.resolve("investigations/Checkout.properties"));
        for (String value : List.of("staging", "api.service", "/private/key", "journalctl"))
            assertFalse(saved.contains(value));
        assertThrows(IllegalArgumentException.class, () -> restarted.load("../Checkout"));
    }

    @Test
    public void rejectsAnIncompleteViewBeforeOfferingToOpenIt() throws Exception {
        var root = home.getRoot().toPath();
        var directory = Files.createDirectory(root.resolve("investigations"));
        Files.writeString(
                directory.resolve("Broken.properties"),
                "sources=1\n0.kind=SSH\n0.target=Orders\n0.position=AUTO\n0.colors=0\n");
        assertThrows(java.io.IOException.class, () -> new Investigation(root).load("Broken"));
    }

    @Test
    public void rejectsAmbiguousAndRemoteFilePaths() {
        var root = home.getRoot().toPath();
        for (String path : List.of(
                root.resolve("other/../secret").toString(),
                "ssh://example/app.log",
                "//server/share/app.log",
                "relative.log",
                root.getRoot().toString())) {
            assertThrows(
                    path,
                    IllegalArgumentException.class,
                    () -> new Investigation.View(
                            Investigation.Kind.FILE,
                            path,
                            false,
                            "",
                            "",
                            true,
                            true,
                            "AUTO",
                            "",
                            "",
                            List.of(),
                            java.util.Map.of()));
        }
    }
}

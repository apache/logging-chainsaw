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
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class JournalBookmarkTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void reopensAndRemovesNamedJournalsWithoutCopyingKeys() throws Exception {
        Path dir = folder.newFolder().toPath();
        Path key = folder.newFile().toPath();
        Files.writeString(key, "private material");
        JournalBookmark saved =
                new JournalBookmark("Example", "dev@example", "checks.service, audit.service", key.toString(), true);
        saved.save(dir);
        JournalBookmark loaded = JournalBookmark.load(dir, "Example");
        assertEquals("dev@example", loaded.host);
        assertEquals(key, loaded.identity);
        assertFalse(Files.readString(dir.resolve("Example.properties")).contains("private material"));
        assertTrue(loaded.command().startsWith("sudo -n journalctl "));
        assertTrue(loaded.command().contains("-o json"));
        assertTrue(loaded.command().endsWith(" -u checks.service -u audit.service"));
        loaded.remove(dir);
        assertFalse(Files.exists(dir.resolve("Example.properties")));
    }

    @Test
    public void restrictsJournalArgumentsAndNames() {
        for (String units : new String[] {"", "a;id", "$(id)", "--all", "a | cat"}) {
            assertThrows(IllegalArgumentException.class, () -> new JournalBookmark("Example", "dev", units, "", false));
        }
        assertThrows(
                IllegalArgumentException.class, () -> new JournalBookmark("../bad", "dev", "test.service", "", false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new JournalBookmark("Example", "-bad", "test.service", "", false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new JournalBookmark("Example", "dev", "test.service", "../key", false));
        assertFalse(new JournalBookmark("Example", "dev", "a.service", "", false)
                .command()
                .contains("sudo"));
    }
}

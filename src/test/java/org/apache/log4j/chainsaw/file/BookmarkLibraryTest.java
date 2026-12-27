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
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class BookmarkLibraryTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void existingSourcesAndLocalFilesShareOneLibrary() throws Exception {
        var root = home.getRoot().toPath();
        new JournalBookmark("Orders", "staging", "api.service", "", false).save(root.resolve("journals"));
        var container = new DockerBookmark.Container("abc123\torders-1\tapp:v1\trunning\tshop\tapi");
        new DockerBookmark("Orders", "default", container, true, 100, true, "", "").save(root.resolve("docker"));
        var file = home.newFile("orders.log").toPath();
        var library = new BookmarkLibrary(root);
        library.addFile("Orders", file, true);
        assertEquals(3, library.entries().size());
        var local = library.entries().stream()
                .filter(e -> e.matches("ORDERS.LOG"))
                .findFirst()
                .orElseThrow();
        assertTrue(local.follow);
        library.update(local, "Development", true);
        var reopened = new BookmarkLibrary(root);
        var favourite =
                reopened.entries().stream().filter(e -> e.favourite).findFirst().orElseThrow();
        assertEquals("Development", favourite.folder);
        assertEquals(file, favourite.file);
        reopened.remove(favourite);
        assertTrue(Files.exists(file));
        assertEquals(2, reopened.entries().size());
        assertTrue(reopened.entries().stream().anyMatch(e -> e.matches("api.service")));
        assertTrue(reopened.entries().stream().anyMatch(e -> e.matches("shop/api")));
    }

    @Test
    public void searchAndOpenOneSourceWithoutConnectingOnBrowse() throws Exception {
        var library = new BookmarkLibrary(home.getRoot().toPath());
        library.addFile("Web", home.newFile("access.log").toPath(), false);
        library.addFile("Server", home.newFile("api.log").toPath(), true);
        var opened = new java.util.ArrayList<BookmarkLibrary.Entry>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = new BookmarkPanel(library, opened::add, new javax.swing.JPopupMenu(), () -> {});
            panel.search.setText("access");
            assertEquals(1, panel.rows.getComponentCount());
            assertTrue(opened.isEmpty());
            var row = (javax.swing.JPanel) panel.rows.getComponent(0);
            ((javax.swing.JButton) row.getComponent(0)).doClick();
            assertEquals("Web", opened.get(0).name);
            assertFalse(opened.get(0).follow);
        });
    }
}

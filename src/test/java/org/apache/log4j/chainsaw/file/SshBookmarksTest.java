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
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SshBookmarksTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void journalEditorCopiesTheChosenHostAndClearsItsKeyWhenTheAddressChanges() throws Exception {
        var key = home.newFile("identity").toPath();
        SwingUtilities.invokeAndWait(() -> {
            var host = new javax.swing.JTextField("old");
            var identity = new javax.swing.JTextField("old key");
            var picker = JournalBookmarksMenu.hostPicker(
                    java.util.Map.of("Lab", new RemoteHost("dev@demo", key)), host, identity);
            assertEquals("old", host.getText());
            picker.setSelectedIndex(1);
            assertEquals("dev@demo", host.getText());
            assertEquals(key.toString(), identity.getText());
            host.setText("other");
            assertEquals("", identity.getText());
            assertEquals(0, picker.getSelectedIndex());
        });
    }

    @Test
    public void namedHostsSurviveRestartWithoutBookmarksOrKeyContents() throws Exception {
        var root = home.getRoot().toPath();
        var key = home.newFile("test key").toPath();
        Files.writeString(key, "private key sentinel");
        var store = new SshHostStore(root);
        var endpoint = new RemoteHost("dev@demo", key);
        store.save("Lab", endpoint, false);
        assertTrue(new BookmarkLibrary(root).entries().isEmpty());
        assertEquals(java.util.Map.of("Lab", endpoint), new SshHostStore(root).load());
        assertFalse(Files.readString(root.resolve("ssh-hosts/Lab.properties")).contains("private key sentinel"));
        var other = new RemoteHost("demo", null);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> store.save("Lab", other, false));
        assertThrows(IllegalArgumentException.class, () -> store.save("../outside", other, false));
        assertThrows(IllegalArgumentException.class, () -> store.remove("../outside"));
        assertEquals(endpoint, store.load().get("Lab"));
        new JournalBookmark("Checks", "demo", "checks.service", "", false).save(root.resolve("journals"));
        store.save("Lab", other, true);
        assertEquals(other, store.load().get("Lab"));
        store.remove("Lab");
        assertTrue(store.load().isEmpty());
        assertEquals(List.of(other), new BookmarkLibrary(root).hosts());
    }

    @Test
    public void pickerCanSaveBeforeDiscoveryAndReuseAHostAcrossSourceTypes() throws Exception {
        var store = new SshHostStore(home.getRoot().toPath());
        var key = home.newFile("identity").toPath();
        var endpoint = new RemoteHost("dev@demo", key);
        store.save("Lab", endpoint, false);
        SwingUtilities.invokeAndWait(() -> {
            var picker = new SshSources(null, List.of(endpoint, new RemoteHost("dev@demo", null)), store);
            assertFalse(picker.saveHost.isEnabled());
            picker.host.setText("new-alias");
            assertTrue(picker.saveHost.isEnabled());
            assertFalse(picker.save.isEnabled());
            assertEquals(3, picker.savedHosts.getItemCount());
            assertTrue(picker.savedHosts.getItemAt(1).contains("Lab"));
            picker.savedHosts.setSelectedIndex(1);
            assertTrue(picker.forgetHost.isEnabled());
            for (var type : SshSources.Mode.values()) {
                picker.mode.setSelectedItem(type);
                assertEquals(endpoint.host(), picker.host.getText());
                assertEquals(key, picker.key);
                assertEquals(0, picker.items.getModel().getSize());
            }
            picker.savedHosts.setSelectedIndex(2);
            assertNull(picker.key);
            assertFalse(picker.forgetHost.isEnabled());
        });
    }

    @Test
    public void openingAnSshBookmarkTwiceSelectsItsTabWithoutStartingAnotherReader() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String previous = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.getRoot().getAbsolutePath());
            SwingUtilities.invokeAndWait(() -> {
                var ui = new LogUI(new SettingsManager());
                try {
                    ui.activateViewer();
                    ui.streamSsh("demo", "journalctl -u app", null, "Orders");
                    var first = ui.getSources().getFirst();
                    ui.streamSsh("demo", "journalctl -u audit", null, "Audits");
                    ui.streamSsh("demo", "journalctl -u app", null, "Orders");
                    assertEquals(2, ui.getSources().size());
                    assertSame(first, ui.getCurrentLogPanel().getLogSource());
                } finally {
                    // Close synchronously before the queued start tasks can run.
                    var tabs = ui.getTabbedPane();
                    for (int i = tabs.getTabCount() - 1; i >= 0; i--) {
                        if (tabs.getComponentAt(i)
                                instanceof org.apache.log4j.chainsaw.components.logpanel.LogPanel panel)
                            ui.closeTab(panel);
                    }
                    ui.dispose();
                }
            });
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    @Test
    public void reuseHostWithKeyAndKeepMetadataWhenEditing() throws Exception {
        var root = home.getRoot().toPath();
        var key = home.newFile("demo.key").toPath();
        Files.writeString(key, "private key sentinel");
        var library = new BookmarkLibrary(root);
        var directory = root.resolve("journals");
        new JournalBookmark("Checks", "demo", "checks.service", key.toString(), true).save(directory);
        library.update(library.entries().getFirst(), "Team", true);
        JournalBookmark.file("Application", "demo", "/var/log/app's log", key.toString())
                .save(directory);
        assertEquals(List.of(new RemoteHost("demo", key)), library.hosts());
        var file = library.entries().getLast();
        assertTrue(file.matches("app's log"));
        assertEquals(RemoteHost.tail("/var/log/app's log"), file.journal.command());
        assertFalse(Files.readString(file.record).contains("private key sentinel"));
        var entry = library.entries().getFirst();
        library.editSsh(entry, new JournalBookmark("Checks", "dev2", "api.service", "", false));
        var edited = library.entries().getFirst();
        assertEquals("dev2", edited.journal.host);
        assertEquals("api.service", edited.journal.units);
        assertNull(edited.journal.identity);
        assertFalse(edited.journal.sudo);
        assertTrue(edited.favourite);
        assertEquals("Team", edited.folder);
        assertEquals(2, library.hosts().size());
        assertThrows(IllegalArgumentException.class, () -> JournalBookmark.file("Bad", "demo", "relative", ""));
        SwingUtilities.invokeAndWait(() -> {
            var picker = new SshSources(null, library.hosts());
            picker.savedHosts.setSelectedIndex(2);
            assertEquals("demo", picker.host.getText());
            assertEquals(key, picker.key);
            picker.host.setText("changed");
            assertNull(picker.key);
            picker.mode.setSelectedItem(SshSources.Mode.COMMAND);
            assertFalse(picker.save.isVisible());
        });
    }

    @Test
    public void savedAndDiscoveredServicesHaveTheSameCommand() throws Exception {
        var root = home.getRoot().toPath();
        var service = new JournalBookmark("System", "lab", "app.service", "", false);
        var user = JournalBookmark.userService("User", "lab", "app.service", "");
        service.save(root);
        user.save(root);
        assertEquals(
                RemoteHost.journal(false, "app.service"),
                JournalBookmark.load(root, "System").command());
        assertEquals(
                RemoteHost.journal(true, "app.service"),
                JournalBookmark.load(root, "User").command());
        assertNotEquals(service.command(), user.command());
        assertThrows(IllegalArgumentException.class, () -> JournalBookmark.systemCommand("app.service; id", false));
    }
}

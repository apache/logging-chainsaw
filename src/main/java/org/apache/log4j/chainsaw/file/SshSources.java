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

import java.awt.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.chainsaw.source.TextLogSource;

/** Choose a log source on a host reached over SSH. */
final class SshSources extends LogSources {
    final JTextField host = new JTextField(32);
    java.nio.file.Path key;
    final JComboBox<String> savedHosts = new JComboBox<>();
    final JButton saveHost = new JButton("Save host…");
    final JButton forgetHost = new JButton("Forget…");
    private final SshHostStore store;
    private final List<RemoteHost> bookmarkHosts;

    private record Choice(String name, RemoteHost remote) {}

    private final List<Choice> choices = new java.util.ArrayList<>();
    final JButton save = new JButton("Save bookmark…");
    private final JLabel identity = new JLabel("SSH defaults");

    SshSources(JavaLayout layout) {
        this(layout, List.of());
    }

    SshSources(JavaLayout layout, List<RemoteHost> hosts) {
        this(
                layout,
                hosts,
                new SshHostStore(SettingsManager.getSettingsDirectory().toPath()));
    }

    SshSources(JavaLayout layout, List<RemoteHost> hosts, SshHostStore store) {
        super(layout, "Stream over SSH", "Connect", "Run on host");
        this.store = store;
        bookmarkHosts = hosts;
        var profiles = row("Saved hosts", savedHosts);
        profiles.add(forgetHost, BorderLayout.EAST);
        header.add(profiles, 0);
        var address = row("SSH host or alias", host);
        address.add(saveHost, BorderLayout.EAST);
        header.add(address, 1);
        savedHosts.setPrototypeDisplayValue("Example host · user@example.org");
        reloadHosts(null);
        savedHosts.addActionListener(e -> {
            var choice = selectedHost();
            forgetHost.setEnabled(choice != null && choice.name() != null);
            if (choice != null
                    && (!host.getText().equals(choice.remote().host())
                            || !java.util.Objects.equals(key, choice.remote().identity()))) {
                host.setText(choice.remote().host());
                setKey(choice.remote().identity());
            }
        });
        saveHost.addActionListener(e -> saveHost());
        forgetHost.addActionListener(e -> forgetHost());
        identity.putClientProperty("html.disable", Boolean.TRUE);
        host.putClientProperty("JTextField.placeholderText", "user@host or SSH alias");
        var choose = new JButton("Choose key…");
        var clear = new JButton("Clear");
        var keys = new JPanel(new BorderLayout(6, 0));
        keys.add(identity);
        keys.add(choose, BorderLayout.EAST);
        keys.add(clear, BorderLayout.WEST);
        choose.addActionListener(e -> {
            var chooser = new JFileChooser();
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                setKey(chooser.getSelectedFile().toPath());
            }
        });
        clear.addActionListener(e -> setKey(null));
        header.add(row("Identity", keys), 2);
        buttons.add(save, buttons.getComponentCount() - 1);
        onEdit(host, () -> setKey(null));
        reset();
    }

    private Choice selectedHost() {
        int index = savedHosts.getSelectedIndex();
        return index > 0 ? choices.get(index - 1) : null;
    }

    private void reloadHosts(String selected) {
        savedHosts.removeAllItems();
        choices.clear();
        savedHosts.addItem("Select a saved host…");
        forgetHost.setEnabled(false);
        var named = store.load();
        named.forEach((name, remote) -> choices.add(new Choice(name, remote)));
        for (var remote : bookmarkHosts) {
            if (!named.containsValue(remote)) choices.add(new Choice(null, remote));
        }
        for (var choice : choices) {
            var remote = choice.remote();
            String label = choice.name() == null ? "Bookmark" : choice.name();
            savedHosts.addItem(label + " · " + remote.host() + " · "
                    + (remote.identity() == null
                            ? "SSH defaults"
                            : remote.identity().toString()));
            if (selected != null && selected.equals(choice.name()))
                savedHosts.setSelectedIndex(savedHosts.getItemCount() - 1);
        }
    }

    private void saveHost() {
        try {
            var endpoint = remote();
            var choice = selectedHost();
            String initial = choice == null || choice.name() == null ? endpoint.host() : choice.name();
            String name = JOptionPane.showInputDialog(this, "Host name for Saved hosts", initial);
            if (name == null) return;
            name = name.strip();
            try {
                store.save(name, endpoint, false);
            } catch (java.nio.file.FileAlreadyExistsException exists) {
                if (JOptionPane.showConfirmDialog(
                                this,
                                "Replace the saved host " + name
                                        + "? Existing bookmarks will keep their connection settings.",
                                "Update SSH host",
                                JOptionPane.OK_CANCEL_OPTION)
                        != JOptionPane.OK_OPTION) return;
                store.save(name, endpoint, true);
            }
            reloadHosts(name);
            status.setText("Host saved. Select a source to continue.");
        } catch (IllegalArgumentException | java.io.IOException ex) {
            status.setText(ex.getMessage());
        }
    }

    private void forgetHost() {
        var choice = selectedHost();
        if (choice == null || choice.name() == null) return;
        if (JOptionPane.showConfirmDialog(
                        this,
                        "Forget " + choice.name() + "? Existing bookmarks and open connections will stay available.",
                        "Forget SSH host",
                        JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) return;
        try {
            store.remove(choice.name());
            reloadHosts(null);
            host.setText("");
            status.setText("Host removed. Bookmarks still supply their own addresses.");
        } catch (java.io.IOException ex) {
            status.setText(ex.getMessage());
        }
    }

    private void setKey(java.nio.file.Path path) {
        key = path;
        identity.setText(path == null ? "SSH defaults" : path.getFileName().toString());
        identity.setToolTipText(path == null ? null : path.toString());
        reset();
    }

    private RemoteHost remote() {
        if (key != null && (!java.nio.file.Files.isRegularFile(key) || !java.nio.file.Files.isReadable(key)))
            throw new IllegalArgumentException("Select a readable SSH identity file.");
        return new RemoteHost(host.getText().strip(), key);
    }

    @Override
    boolean hasHost() {
        return !host.getText().isBlank();
    }

    @Override
    LogHost logHost() {
        return remote();
    }

    @Override
    String hostLabel() {
        return "SSH " + remote().host();
    }

    @Override
    TextLogSource stream(String label, String command, boolean journal, Consumer<String> status) {
        return TextLogSource.remote(label, command, remote()::command, journal, status);
    }

    @Override
    void reset() {
        super.reset();
        var type = selected();
        save.setVisible(layout == null && (type == Mode.SYSTEM || type == Mode.USER || type == Mode.FILE));
        saveHost.setEnabled(hasHost());
    }

    @Override
    void updateFollow() {
        super.updateFollow();
        save.setEnabled(follow.isEnabled());
    }

    void showDialog(LogUI ui, JournalBookmarksMenu bookmarks) {
        save.addActionListener(e -> {
            try {
                var endpoint = remote();
                var name = JOptionPane.showInputDialog(this, "Bookmark name");
                if (name == null) return;
                String keyPath = key == null ? "" : key.toString();
                String target = selected() == Mode.FILE
                        ? path.getText()
                        : items.getSelectedValue().toString();
                var bookmark =
                        switch (selected()) {
                            case FILE -> JournalBookmark.file(name.strip(), endpoint.host(), target, keyPath);
                            case USER -> JournalBookmark.userService(name.strip(), endpoint.host(), target, keyPath);
                            case SYSTEM -> new JournalBookmark(name.strip(), endpoint.host(), target, keyPath, false);
                            default -> throw new IllegalStateException();
                        };
                bookmarks.save(bookmark);
                status.setText("Saved " + bookmark.name + ". Select Follow to open it.");
            } catch (java.nio.file.FileAlreadyExistsException ex) {
                status.setText("Choose a different bookmark name.");
            } catch (IllegalArgumentException | java.io.IOException ex) {
                status.setText(ex.getMessage());
            }
        });
        showDialog(ui);
    }
}

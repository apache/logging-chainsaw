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
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.TextLogSource;

public final class JournalBookmarksMenu extends JMenu {
    private final Path directory =
            SettingsManager.getSettingsDirectory().toPath().resolve("journals");
    private final LogUI ui;
    private final BookmarkLibrary library = new BookmarkLibrary(directory.getParent());
    private final DockerMenu docker;
    private final Kubernetes kube = new Kubernetes(() -> new ProcessBuilder("kubectl"));
    private final CloudWatchLogs cloudWatch = new CloudWatchLogs(() -> new ProcessBuilder("aws"));

    public JournalBookmarksMenu(LogUI ui) {
        super("Bookmarks");
        this.ui = ui;
        docker = new DockerMenu(ui, this::refresh);
        refresh();
    }

    void openKubernetesLogs() {
        var dialog = new JDialog(ui, "Open Kubernetes logs", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var picker = new KubernetesPicker(kube);
        picker.open.addActionListener(e -> {
            var target = picker.selection();
            dialog.dispose();
            connectKubernetes(target, null);
        });
        picker.save.addActionListener(e -> {
            var target = picker.selection();
            String name = JOptionPane.showInputDialog(
                    dialog, "Bookmark name", "Bookmark Kubernetes logs", JOptionPane.PLAIN_MESSAGE);
            if (name == null) return;
            name = name.strip();
            try {
                library.addKubernetes(name, target);
                refresh();
                dialog.dispose();
                connectKubernetes(target, name);
            } catch (FileAlreadyExistsException ex) {
                error("Choose a different Kubernetes bookmark name.");
            } catch (IOException | IllegalArgumentException ex) {
                error(ex.getMessage());
            }
        });
        dialog.setContentPane(picker);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setMinimumSize(dialog.getSize());
        dialog.setLocationRelativeTo(ui);
        dialog.setVisible(true);
    }

    LogPanel connectKubernetes(Kubernetes.Selection target, String name) {
        var source = kube.stream(target, ui::streamStatus);
        source.setBookmarkName(name);
        return ui.openRemoteLog(source);
    }

    void openCloudWatchLogs() {
        var dialog = new JDialog(ui, "Follow AWS CloudWatch log stream", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var picker = new CloudWatchLogsPicker();
        picker.open.addActionListener(e -> {
            var target = picker.target();
            if (target == null) return;
            dialog.dispose();
            connectCloudWatch(target, null);
        });
        picker.save.addActionListener(e -> {
            var target = picker.target();
            if (target == null) return;
            String name = JOptionPane.showInputDialog(
                    dialog, "Bookmark name", "Bookmark AWS CloudWatch log stream", JOptionPane.PLAIN_MESSAGE);
            if (name == null) return;
            name = name.strip();
            try {
                library.addCloudWatch(name, target);
                refresh();
                dialog.dispose();
                connectCloudWatch(target, name);
            } catch (FileAlreadyExistsException ex) {
                error("Choose a different AWS bookmark name.");
            } catch (IOException | IllegalArgumentException ex) {
                error(ex.getMessage());
            }
        });
        dialog.setContentPane(picker);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setMinimumSize(dialog.getSize());
        dialog.setLocationRelativeTo(ui);
        dialog.setVisible(true);
    }

    LogPanel connectCloudWatch(CloudWatchLogs.Target target, String name) {
        var source = cloudWatch.stream(target, ui::streamStatus);
        source.setBookmarkName(name);
        return ui.openRemoteLog(source);
    }

    public void openDockerLogs() {
        docker.create();
    }

    private List<BookmarkLibrary.Entry> saved = List.of();

    List<BookmarkLibrary.Entry> saved() {
        return saved;
    }

    List<RemoteHost> hosts() {
        return library.hosts();
    }

    void save(JournalBookmark bookmark) throws IOException {
        bookmark.save(directory);
        refresh();
    }

    public void refresh() {
        removeAll();
        var browse = add("Open bookmarks…");
        browse.setAccelerator(KeyStroke.getKeyStroke(
                java.awt.event.KeyEvent.VK_B,
                java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()
                        | java.awt.event.InputEvent.SHIFT_DOWN_MASK));
        browse.addActionListener(event -> browse());
        addSeparator();
        var previous = saved;
        saved = library.entries();
        firePropertyChange("saved", previous, saved);
        for (var entry : saved) {
            if (!entry.favourite && entry.journal == null && entry.kubernetes == null && entry.cloudWatch == null)
                continue;
            var item = add((entry.favourite ? "★  " : "") + entry.name + " · " + entry.type);
            item.setToolTipText(entry.target);
            item.setEnabled(entry.available());
            item.addActionListener(event -> open(entry));
        }
        if (getItemCount() > 2) addSeparator();
        add("Add file…").addActionListener(event -> addFile());
        add("Add SSH host…").addActionListener(event -> new SshSources(null, hosts()).showDialog(ui, this));
        add("Add SSH journal…").addActionListener(event -> editBookmark(null));
        docker.refresh();
        add(docker);
    }

    void open(BookmarkLibrary.Entry entry) {
        if (entry.journal != null) connect(entry.journal);
        else if (entry.kubernetes != null) connectKubernetes(entry.kubernetes, entry.name);
        else if (entry.cloudWatch != null) connectCloudWatch(entry.cloudWatch, entry.name);
        else if (entry.docker != null) docker.discover(entry.docker.context, entry.docker);
        else ui.openLogFile(entry.file.toFile(), entry.follow);
    }

    void browse() {
        JDialog dialog = new JDialog(ui, "Bookmarks", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var menu = new JPopupMenu();
        var panel = new BookmarkPanel(
                library,
                entry -> {
                    dialog.dispose();
                    open(entry);
                },
                menu,
                this::refresh,
                this::editBookmark);
        menu.add("Local file…").addActionListener(e -> {
            addFile();
            panel.reload();
        });
        menu.add("SSH host…").addActionListener(e -> {
            dialog.dispose();
            new SshSources(null, hosts()).showDialog(ui, this);
        });
        menu.add("SSH journal…").addActionListener(e -> {
            editBookmark(null);
            panel.reload();
        });
        menu.add("Docker container…").addActionListener(e -> {
            dialog.dispose();
            docker.create();
        });
        menu.add("Kubernetes pod…").addActionListener(e -> {
            dialog.dispose();
            openKubernetesLogs();
        });
        menu.add("AWS CloudWatch log stream…").addActionListener(e -> {
            dialog.dispose();
            openCloudWatchLogs();
        });
        dialog.setContentPane(panel);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setMinimumSize(new java.awt.Dimension(610, 340));
        dialog.setLocationRelativeTo(ui);
        dialog.setVisible(true);
    }

    private void addFile() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(ui) != JFileChooser.APPROVE_OPTION) return;
        var file = chooser.getSelectedFile();
        String suggested =
                file.getName().replaceAll("[^a-zA-Z0-9 _-]", " ").strip().replaceFirst("^[-_ ]+", "");
        JTextField name = new JTextField(suggested.substring(0, Math.min(64, suggested.length())), 30);
        JCheckBox follow = new JCheckBox("Follow new lines", true);
        while (JOptionPane.showConfirmDialog(
                        ui,
                        new Object[] {"Bookmark name", name, follow},
                        "Add file",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE)
                == JOptionPane.OK_OPTION) {
            try {
                library.addFile(name.getText().strip(), file.toPath(), follow.isSelected());
                refresh();
                return;
            } catch (FileAlreadyExistsException ex) {
                error("Choose a different file bookmark name.");
            } catch (IOException | IllegalArgumentException ex) {
                error(ex.getMessage());
            }
        }
    }

    LogPanel connect(JournalBookmark bookmark) {
        try {
            if (bookmark.identity != null
                    && (!Files.isRegularFile(bookmark.identity) || !Files.isReadable(bookmark.identity)))
                throw new IllegalArgumentException("Select a readable SSH identity file.");
            var remote = new RemoteHost(bookmark.host, bookmark.identity);
            var source = TextLogSource.remote(
                    bookmark.name + " · SSH " + bookmark.host,
                    bookmark.command(),
                    remote::command,
                    bookmark.path == null,
                    ui::streamStatus);
            source.setBookmarkName(bookmark.name);
            return ui.openRemoteLog(source);
        } catch (IllegalArgumentException ex) {
            error(ex.getMessage());
            return null;
        }
    }

    void openDocker(DockerBookmark bookmark, Consumer<LogPanel> opened) {
        docker.discover(bookmark.context, bookmark, opened);
    }

    static JComboBox<String> hostPicker(java.util.Map<String, RemoteHost> hosts, JTextField host, JTextField identity) {
        var picker = new JComboBox<String>();
        picker.addItem("Select a saved host…");
        hosts.keySet().forEach(picker::addItem);
        picker.getAccessibleContext().setAccessibleName("Saved hosts");
        boolean[] selecting = {false};
        SshSources.onEdit(host, () -> {
            if (!selecting[0]) {
                picker.setSelectedIndex(0);
                identity.setText("");
            }
        });
        picker.addActionListener(event -> {
            if (picker.getSelectedIndex() <= 0) return;
            var remote = hosts.get(picker.getSelectedItem());
            selecting[0] = true;
            try {
                host.setText(remote.host());
                identity.setText(
                        remote.identity() == null ? "" : remote.identity().toString());
            } finally {
                selecting[0] = false;
            }
        });
        return picker;
    }

    private void editBookmark(BookmarkLibrary.Entry original) {
        JTextField name = new JTextField(32);
        JTextField host = new JTextField();
        JTextField units = new JTextField();
        JCheckBox sudo = new JCheckBox("Use sudo -n for journalctl");
        JTextField identity = new JTextField();
        identity.setEditable(false);
        var savedBookmark = original == null ? null : original.journal;
        boolean file = savedBookmark != null && savedBookmark.path != null;
        boolean user = savedBookmark != null && savedBookmark.user;
        if (savedBookmark != null) {
            name.setText(savedBookmark.name);
            name.setEditable(false);
            host.setText(savedBookmark.host);
            units.setText(file ? savedBookmark.path : savedBookmark.units);
            identity.setText(savedBookmark.identity == null ? "" : savedBookmark.identity.toString());
            sudo.setSelected(savedBookmark.sudo);
            sudo.setVisible(!file && !user);
        }
        JButton browse = new JButton("Choose identity file…");
        browse.addActionListener(event -> {
            JFileChooser chooser = new JFileChooser();
            if (chooser.showOpenDialog(ui) == JFileChooser.APPROVE_OPTION) {
                identity.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        JButton clear = new JButton("Use SSH defaults");
        clear.addActionListener(event -> identity.setText(""));
        JPanel buttons = new JPanel();
        buttons.add(browse);
        buttons.add(clear);
        var profiles = hostPicker(new SshHostStore(directory.getParent()).load(), host, identity);
        profiles.setVisible(profiles.getItemCount() > 1);
        Object[] fields = {
            "Bookmark name",
            name,
            profiles,
            "SSH host or alias",
            host,
            file ? "Absolute log file path" : user ? "User service" : "Systemd units, e.g. ssh.service, docker.service",
            units,
            sudo,
            "Optional identity file · only the path is saved locally",
            identity,
            buttons,
            original == null
                    ? "Select the saved bookmark to follow the journal."
                    : "Changes apply the next time you open this bookmark."
        };
        while (JOptionPane.showConfirmDialog(
                        ui,
                        fields,
                        original == null ? "Add SSH journal" : "Edit SSH bookmark",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE)
                == JOptionPane.OK_OPTION) {
            try {
                var title = name.getText().strip();
                var endpoint = host.getText().strip();
                var key = identity.getText();
                var target = units.getText();
                var bookmark = file
                        ? JournalBookmark.file(title, endpoint, target, key)
                        : user
                                ? JournalBookmark.userService(title, endpoint, target.strip(), key)
                                : new JournalBookmark(title, endpoint, target, key, sudo.isSelected());
                if (original == null) bookmark.save(directory);
                else library.editSsh(original, bookmark);
                refresh();
                return;
            } catch (FileAlreadyExistsException ex) {
                error("Choose a different bookmark name.");
            } catch (IOException | IllegalArgumentException ex) {
                error(ex.getMessage());
            }
        }
    }

    private void error(String message) {
        JOptionPane.showMessageDialog(ui, message, "Bookmarks", JOptionPane.WARNING_MESSAGE);
    }
}

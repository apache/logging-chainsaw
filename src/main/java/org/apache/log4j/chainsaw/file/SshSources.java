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
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.chainsaw.source.TextLogSource;

final class SshSources extends JPanel {
    enum Mode {
        SYSTEM("System services"),
        USER("User services"),
        FILE("Log file"),
        DOCKER("Docker containers"),
        BOOT("System journal · current boot"),
        KERNEL("Kernel messages"),
        COMMAND("Custom command");

        final String label;

        Mode(String label) {
            this.label = label;
        }

        public String toString() {
            return label;
        }

        boolean discover() {
            return this == SYSTEM || this == USER || this == DOCKER;
        }
    }

    final JTextField host = new JTextField(32);
    final JTextField path = new JTextField(32);
    final JTextField search = new JTextField(32);
    final JComboBox<Mode> mode = new JComboBox<>();
    final JList<Object> items = new JList<>();
    final JButton follow = new JButton("Follow");
    private final JButton connect = new JButton("Connect");
    private final JTextField command = new JTextField(32);
    private final JLabel status = new JLabel(" ");
    private final JPanel body = new JPanel(new BorderLayout(6, 6));
    private final JavaLayout layout;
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
    private List<?> results = List.of();
    private SwingWorker<List<?>, Void> worker;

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
        super(new BorderLayout(10, 12));
        this.store = store;
        bookmarkHosts = hosts;
        this.layout = layout;
        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        for (Mode option : Mode.values()) {
            if (layout == null || option == Mode.FILE || option == Mode.COMMAND || option == Mode.DOCKER)
                mode.addItem(option);
        }
        var header = new JPanel(new GridLayout(0, 1, 0, 6));
        var profiles = row("Saved hosts", savedHosts);
        profiles.add(forgetHost, BorderLayout.EAST);
        header.add(profiles);
        var address = row("SSH host or alias", host);
        address.add(saveHost, BorderLayout.EAST);
        header.add(address);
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
        path.putClientProperty("JTextField.placeholderText", "/var/log/application.log");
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
        header.add(row("Identity", keys));
        var source = row("Source", mode);
        source.add(connect, BorderLayout.EAST);
        header.add(source);
        add(header, BorderLayout.NORTH);
        add(body);
        var bottom = new JPanel(new BorderLayout(6, 8));
        bottom.add(status, BorderLayout.NORTH);
        var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        var cancel = new JButton("Cancel");
        cancel.addActionListener(e -> SwingUtilities.getWindowAncestor(this).dispose());
        buttons.add(cancel);
        buttons.add(save);
        buttons.add(follow);
        bottom.add(buttons);
        add(bottom, BorderLayout.SOUTH);
        items.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        items.setVisibleRowCount(9);
        items.getAccessibleContext().setAccessibleName("Available sources");
        items.addListSelectionListener(e -> updateFollow());
        mode.addActionListener(e -> reset());
        connect.addActionListener(e -> discover());
        onEdit(host, () -> setKey(null));
        onEdit(search, this::filter);
        onEdit(path, this::updateFollow);
        onEdit(command, this::updateFollow);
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

    private static JPanel row(String text, JComponent field) {
        var row = new JPanel(new BorderLayout(10, 0));
        var label = new JLabel(text);
        label.setLabelFor(field);
        label.setPreferredSize(new Dimension(label.getFont().getSize() * 10, label.getPreferredSize().height));
        row.add(label, BorderLayout.WEST);
        row.add(field);
        return row;
    }

    static void onEdit(JTextField field, Runnable run) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) {
                run.run();
            }

            public void insertUpdate(DocumentEvent e) {
                run.run();
            }

            public void removeUpdate(DocumentEvent e) {
                run.run();
            }
        });
    }

    private Mode selected() {
        return (Mode) mode.getSelectedItem();
    }

    private void cancelDiscovery() {
        if (worker != null) worker.cancel(true);
        worker = null;
    }

    @Override
    public void removeNotify() {
        cancelDiscovery();
        super.removeNotify();
    }

    private void setKey(java.nio.file.Path path) {
        key = path;
        identity.setText(path == null ? "SSH defaults" : path.getFileName().toString());
        identity.setToolTipText(path == null ? null : path.toString());
        reset();
    }

    private void reset() {
        cancelDiscovery();
        var type = selected();
        save.setVisible(layout == null && (type == Mode.SYSTEM || type == Mode.USER || type == Mode.FILE));
        body.removeAll();
        search.setText("");
        showItems(List.of());
        connect.setText("Connect");
        connect.setVisible(type.discover());
        connect.setEnabled(!host.getText().isBlank());
        saveHost.setEnabled(!host.getText().isBlank());
        if (type.discover()) {
            body.add(row("Search", search), BorderLayout.NORTH);
            body.add(new JScrollPane(items));
            status.setText("Connect to list running " + type.label.toLowerCase(Locale.ROOT) + ".");
        } else if (type == Mode.FILE) {
            body.add(row("Absolute path", path), BorderLayout.NORTH);
            status.setText("Read the last 250 lines and follow the file across rotation.");
        } else if (type == Mode.COMMAND) {
            body.add(row("Command", command), BorderLayout.NORTH);
            status.setText("Only run commands you trust. Do not enter passwords.");
        } else {
            status.setText("Read the last 100 journal entries and follow new messages.");
        }
        updateFollow();
        var window = SwingUtilities.getWindowAncestor(this);
        if (window instanceof JDialog && window.isShowing()) {
            window.setSize(window.getWidth(), type.discover() ? 520 : 350);
        }
        revalidate();
        repaint();
    }

    private void updateFollow() {
        follow.setText(selected() == Mode.COMMAND ? "Run on host" : "Follow");
        follow.setEnabled(!host.getText().isBlank()
                && switch (selected()) {
                    case FILE -> !path.getText().isBlank();
                    case COMMAND -> !command.getText().isBlank();
                    case SYSTEM, USER, DOCKER -> items.getSelectedIndex() >= 0;
                    default -> true;
                });
        save.setEnabled(follow.isEnabled());
    }

    private RemoteHost remote() {
        if (key != null && (!java.nio.file.Files.isRegularFile(key) || !java.nio.file.Files.isReadable(key)))
            throw new IllegalArgumentException("Select a readable SSH identity file.");
        return new RemoteHost(host.getText().strip(), key);
    }

    private void discover() {
        RemoteHost remote;
        try {
            remote = remote();
        } catch (IllegalArgumentException ex) {
            status.setText(ex.getMessage());
            return;
        }
        var type = selected();
        showItems(List.of());
        connect.setEnabled(false);
        status.setText("Connecting…");
        worker = new SwingWorker<>() {
            protected List<?> doInBackground() throws Exception {
                return type == Mode.DOCKER ? DockerBookmark.running(remote) : remote.services(type == Mode.USER);
            }

            protected void done() {
                if (worker != this || isCancelled()) return;
                connect.setEnabled(true);
                connect.setText("Refresh");
                try {
                    showItems(get());
                    status.setText(
                            results.isEmpty()
                                    ? "No running sources found."
                                    : results.size() + " running · Select one to follow.");
                } catch (ExecutionException ex) {
                    status.setText(ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        worker.execute();
    }

    void showItems(List<?> values) {
        results = values;
        filter();
    }

    private void filter() {
        String term = search.getText().strip().toLowerCase(Locale.ROOT);
        items.setListData(results.stream()
                .filter(item -> item.toString().toLowerCase(Locale.ROOT).contains(term))
                .toArray());
        if (items.getModel().getSize() > 0) items.setSelectedIndex(0);
        updateFollow();
    }

    void showDialog(LogUI ui, JournalBookmarksMenu bookmarks) {
        var dialog = new JDialog(ui, "Stream over SSH", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(this);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), WHEN_IN_FOCUSED_WINDOW);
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
        follow.addActionListener(e -> {
            try {
                ui.openRemoteLog(source(ui));
                dialog.dispose();
            } catch (IllegalArgumentException ex) {
                status.setText(ex.getMessage());
            }
        });
        dialog.pack();
        dialog.setSize(Math.max(620, dialog.getWidth()), selected().discover() ? 520 : 350);
        dialog.setLocationRelativeTo(ui);
        dialog.setVisible(true);
    }

    private TextLogSource source(LogUI ui) {
        var remote = remote();
        var type = selected();
        String label = "SSH " + remote.host();
        TextLogSource source;
        if (type == Mode.DOCKER) {
            var item = (DockerBookmark.Container) items.getSelectedValue();
            source = TextLogSource.dockerFollow(
                    label + " · Docker " + DockerPicker.label(item),
                    since -> remote.command("docker logs " + (since == null ? "--tail 250" : "--since " + since)
                            + " --timestamps --follow " + item.id),
                    ui::streamStatus);
        } else {
            String cmd =
                    switch (type) {
                        case FILE -> RemoteHost.tail(path.getText());
                        case COMMAND -> command.getText();
                        case SYSTEM, USER -> RemoteHost.journal(
                                type == Mode.USER, items.getSelectedValue().toString());
                        case BOOT -> "journalctl -b -n 100 -f -o json --no-pager";
                        case KERNEL -> "journalctl -k -n 100 -f -o json --no-pager";
                        default -> throw new IllegalStateException();
                    };
            String name =
                    switch (type) {
                        case SYSTEM, USER -> items.getSelectedValue().toString();
                        case FILE -> path.getText().substring(path.getText().lastIndexOf('/') + 1);
                        default -> type.label;
                    };
            source = TextLogSource.remote(
                    label + " · " + name.replaceAll("[^a-zA-Z0-9._@ -]", "_"),
                    cmd,
                    remote::command,
                    type != Mode.COMMAND && type != Mode.FILE,
                    ui::streamStatus);
        }
        source.setLayout(layout);
        return source;
    }
}

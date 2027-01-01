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
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.chainsaw.source.TextLogSource;

/**
 * Choose a log source on one machine. Subclasses supply the machine and any fields needed to reach it.
 * They must call {@link #reset()} at the end of their constructor.
 */
abstract class LogSources extends JPanel {
    enum Mode {
        SYSTEM("System services[journalctl --unit ...]"),
        USER("User services[journalctl --user --unit ...]"),
        FILE("Log file"),
        DOCKER("Docker containers"),
        BOOT("System journal · current boot[journalctl -b]"),
        KERNEL("Kernel messages[journalctl -k]"),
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

    final JTextField path = new JTextField(32);
    final JTextField search = new JTextField(32);
    final JComboBox<Mode> mode = new JComboBox<>();
    final JList<Object> items = new JList<>();
    final JButton follow = new JButton("Follow");
    final JPanel header = new JPanel(new GridLayout(0, 1, 0, 6));
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
    final JLabel status = new JLabel(" ");
    final JavaLayout layout;
    final JTextField command = new JTextField(32);
    private final JButton connect = new JButton();
    private final JPanel body = new JPanel(new BorderLayout(6, 6));
    private final String title;
    private final String connectText;
    private final String runText;
    private List<?> results = List.of();
    private SwingWorker<List<?>, Void> worker;

    LogSources(JavaLayout layout, String title, String connectText, String runText) {
        super(new BorderLayout(10, 12));
        this.layout = layout;
        this.title = title;
        this.connectText = connectText;
        this.runText = runText;
        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        for (Mode option : Mode.values()) {
            if (layout == null || option == Mode.FILE || option == Mode.COMMAND || option == Mode.DOCKER)
                mode.addItem(option);
        }
        path.putClientProperty("JTextField.placeholderText", "/var/log/application.log");
        var source = row("Source", mode);
        source.add(connect, BorderLayout.EAST);
        header.add(source);
        add(header, BorderLayout.NORTH);
        add(body);
        var bottom = new JPanel(new BorderLayout(6, 8));
        bottom.add(status, BorderLayout.NORTH);
        var cancel = new JButton("Cancel");
        cancel.addActionListener(e -> SwingUtilities.getWindowAncestor(this).dispose());
        buttons.add(cancel);
        buttons.add(follow);
        bottom.add(buttons);
        add(bottom, BorderLayout.SOUTH);
        items.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        items.setVisibleRowCount(9);
        items.getAccessibleContext().setAccessibleName("Available sources");
        items.addListSelectionListener(e -> updateFollow());
        mode.addActionListener(e -> reset());
        connect.addActionListener(e -> discover());
        onEdit(search, this::filter);
        onEdit(path, this::updateFollow);
        onEdit(command, this::updateFollow);
    }

    /** Whether a machine has been named. This does not check the connection. */
    abstract boolean hasHost();

    /** The selected machine. Throws IllegalArgumentException with a message for the user if it is invalid. */
    abstract LogHost logHost();

    /** The start of the tab name. */
    abstract String hostLabel();

    abstract TextLogSource stream(String label, String command, boolean journal, Consumer<String> status);

    static JPanel row(String text, JComponent field) {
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

    Mode selected() {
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

    /** Discard listed items and show the fields for the selected source. */
    void reset() {
        cancelDiscovery();
        var type = selected();
        body.removeAll();
        search.setText("");
        showItems(List.of());
        connect.setText(connectText);
        connect.setVisible(type.discover());
        connect.setEnabled(hasHost());
        if (type.discover()) {
            body.add(row("Search", search), BorderLayout.NORTH);
            body.add(new JScrollPane(items));
            status.setText("Select " + connectText + " to show running " + type.label.toLowerCase(Locale.ROOT) + ".");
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

    void updateFollow() {
        follow.setText(selected() == Mode.COMMAND ? runText : "Follow");
        follow.setEnabled(hasHost()
                && switch (selected()) {
                    case FILE -> !path.getText().isBlank();
                    case COMMAND -> !command.getText().isBlank();
                    case SYSTEM, USER, DOCKER -> items.getSelectedIndex() >= 0;
                    default -> true;
                });
    }

    private void discover() {
        LogHost target;
        try {
            target = logHost();
        } catch (IllegalArgumentException ex) {
            status.setText(ex.getMessage());
            return;
        }
        var type = selected();
        showItems(List.of());
        connect.setEnabled(false);
        status.setText("Listing running " + type.label.toLowerCase(Locale.ROOT) + "…");
        worker = new SwingWorker<>() {
            protected List<?> doInBackground() throws Exception {
                return type == Mode.DOCKER ? DockerBookmark.running(target) : target.services(type == Mode.USER);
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

    void showDialog(LogUI ui) {
        var dialog = new JDialog(ui, title, true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(this);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), WHEN_IN_FOCUSED_WINDOW);
        follow.addActionListener(e -> {
            try {
                ui.openRemoteLog(source(ui::streamStatus));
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

    TextLogSource source(Consumer<String> onStatus) {
        var target = logHost();
        var type = selected();
        String label = hostLabel();
        TextLogSource source;
        if (type == Mode.DOCKER) {
            var item = (DockerBookmark.Container) items.getSelectedValue();
            source = TextLogSource.dockerFollow(
                    label + " · Docker " + DockerPicker.label(item),
                    since -> target.command("docker logs " + (since == null ? "--tail 250" : "--since " + since)
                            + " --timestamps --follow " + item.id),
                    onStatus);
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
            source = stream(
                    label + " · " + name.replaceAll("[^a-zA-Z0-9._@ -]", "_"),
                    cmd,
                    type != Mode.COMMAND && type != Mode.FILE,
                    onStatus);
        }
        source.setLayout(layout);
        return source;
    }
}

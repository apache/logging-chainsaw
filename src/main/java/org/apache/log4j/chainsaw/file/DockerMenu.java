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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;

final class DockerMenu extends JMenu {
    private static final java.util.function.Supplier<ProcessBuilder> CLI = () -> new ProcessBuilder("docker");
    private final Path directory =
            SettingsManager.getSettingsDirectory().toPath().resolve("docker");
    private final LogUI ui;

    private final Runnable changed;
    private int discoveries;

    DockerMenu(LogUI ui, Runnable changed) {
        super("Docker");
        this.ui = ui;
        this.changed = changed;
    }

    void refresh() {
        removeAll();
        add("Add container…").addActionListener(e -> create());
        String[] files = directory.toFile().list((dir, file) -> file.endsWith(".properties"));
        if (files == null || files.length == 0) return;
        Arrays.sort(files);
        addSeparator();
        JMenu remove = new JMenu("Remove bookmark");
        for (String file : files) {
            String name = file.substring(0, file.length() - 11);
            try {
                var bookmark = DockerBookmark.load(directory, name);
                var item = add(name);
                item.setToolTipText(bookmark.context + " · " + bookmark.target);
                item.addActionListener(e -> discover(bookmark.context, bookmark));
            } catch (IOException | IllegalArgumentException invalid) {
                add("Unavailable · " + name).setEnabled(false);
            }
            remove.add(name).addActionListener(e -> {
                if (JOptionPane.showConfirmDialog(
                                ui, "Remove Docker bookmark " + name + "?", "Docker", JOptionPane.YES_NO_OPTION)
                        != JOptionPane.YES_OPTION) return;
                try {
                    Files.delete(directory.resolve(file));
                    changed.run();
                } catch (IOException ex) {
                    error(ex.getMessage());
                }
            });
        }
        add(remove);
    }

    void create() {
        var dialog = new JDialog(ui, "Open Docker logs", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var picker = new DockerPicker(CLI);
        picker.open.addActionListener(e -> {
            var selected = picker.selected();
            var source = picker.temporary();
            dialog.dispose();
            ui.openRemoteLog(source.source(CLI, selected, ui::streamStatus));
        });
        picker.save.addActionListener(e -> {
            var selected = picker.selected();
            String context = picker.context().name();
            dialog.dispose();
            configure(context, selected);
        });
        dialog.setContentPane(picker);
        dialog.getRootPane().setDefaultButton(picker.open);
        dialog.getRootPane()
                .registerKeyboardAction(
                        e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(ui);
        picker.load();
        dialog.setVisible(true);
    }

    void discover(String context, DockerBookmark saved) {
        discover(context, saved, panel -> {});
    }

    void discover(String context, DockerBookmark saved, Consumer<LogPanel> opened) {
        discoveries++;
        setEnabled(false);
        setText("Listing containers…");
        new SwingWorker<List<DockerBookmark.Container>, Void>() {
            @Override
            protected List<DockerBookmark.Container> doInBackground() throws Exception {
                return saved.matches(CLI);
            }

            @Override
            protected void done() {
                if (--discoveries == 0) {
                    setText("Docker");
                    setEnabled(true);
                }
                if (!ui.isDisplayable()) return;
                try {
                    var choices = get();
                    if (choices.isEmpty()) {
                        error("No matching running container in " + context + ".");
                        return;
                    }
                    var selected = choices.get(0);
                    if (choices.size() > 1) {
                        selected = (DockerBookmark.Container) JOptionPane.showInputDialog(
                                ui,
                                "Running containers in " + context,
                                "Docker logs",
                                JOptionPane.PLAIN_MESSAGE,
                                null,
                                choices.toArray(),
                                selected);
                        if (selected == null) return;
                    }
                    opened.accept(open(saved, selected));
                } catch (ExecutionException ex) {
                    error(ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void configure(String context, DockerBookmark.Container selected) {
        var name = new JTextField(DockerPicker.label(selected), 28);
        var tail = new JSpinner(new SpinnerNumberModel(250, 1, 10000, 100));
        var follow = new JCheckBox("Follow new events", true);
        var compose =
                new JCheckBox("Track Compose service " + selected.project + "/" + selected.service, selected.compose());
        compose.setVisible(selected.compose());
        var custom = new JCheckBox("Preview a Java layout before saving");
        Object[] fields = {
            context + " · " + selected.name,
            "Bookmark name",
            name,
            "Initial lines per stream (1–10,000)",
            tail,
            follow,
            compose,
            custom
        };
        while (JOptionPane.showConfirmDialog(
                        ui,
                        fields,
                        "Save and open Docker logs",
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE)
                == JOptionPane.OK_OPTION) {
            try {
                tail.commitEdit();
                String dialect = "";
                String pattern = "";
                if (custom.isSelected()) {
                    var preview = new LayoutPreview();
                    while (!preview.hasApproval()) {
                        if (JOptionPane.showConfirmDialog(
                                        ui,
                                        preview,
                                        "Preview Java layout",
                                        JOptionPane.OK_CANCEL_OPTION,
                                        JOptionPane.PLAIN_MESSAGE)
                                != JOptionPane.OK_OPTION) return;
                        if (!preview.hasApproval()) error("Preview a matching header first.");
                    }
                    var layout = preview.bookmarkLayout();
                    dialect = layout.dialect();
                    pattern = layout.pattern();
                }
                var bookmark = new DockerBookmark(
                        name.getText().trim(),
                        context,
                        selected,
                        compose.isSelected(),
                        (Integer) tail.getValue(),
                        follow.isSelected(),
                        dialect,
                        pattern);
                bookmark.save(directory);
                changed.run();
                open(bookmark, selected);
                return;
            } catch (FileAlreadyExistsException duplicate) {
                error("Choose a different Docker bookmark name.");
            } catch (java.text.ParseException | IOException | IllegalArgumentException ex) {
                error(ex.getMessage());
            }
        }
    }

    private LogPanel open(DockerBookmark bookmark, DockerBookmark.Container selected) {
        var source = bookmark.source(CLI, selected, ui::streamStatus);
        source.setBookmarkName(bookmark.name);
        return ui.openRemoteLog(source);
    }

    private void error(String text) {
        JOptionPane.showMessageDialog(ui, text, "Docker logs", JOptionPane.WARNING_MESSAGE);
    }
}

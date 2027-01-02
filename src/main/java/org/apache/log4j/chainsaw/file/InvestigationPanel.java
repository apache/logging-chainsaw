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
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.file.Investigation.*;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.rule.ColorRule;
import org.apache.log4j.rule.ExpressionRule;

final class InvestigationPanel extends JPanel {
    final List<JCheckBox> choices = new ArrayList<>();
    final JButton open = new JButton("Open selected sources");
    final JButton cancel = new JButton("Cancel");

    private static Investigation store() {
        return new Investigation(SettingsManager.getSettingsDirectory().toPath());
    }

    static void save(LogUI ui) {
        var views = capture(ui);
        if (views.isEmpty()) {
            JOptionPane.showMessageDialog(ui, "Open a local file or a saved remote bookmark first.");
            return;
        }
        var name = new JTextField(32);
        var label = new JLabel("Investigation name");
        label.setLabelFor(name);
        name.getAccessibleContext().setAccessibleDescription("Search text is stored in plain text.");
        int omitted = ui.getSources().size() - views.size();
        var fields = new Object[] {
            label,
            name,
            "Save " + views.size() + " source(s), filters, highlights and layout on this computer.",
            "Search text is stored in plain text. Log events and commands are excluded.",
            omitted == 0
                    ? ""
                    : "Skipped " + omitted + " temporary remote source(s). Open them from Bookmarks to include them."
        };
        var store = store();
        while (JOptionPane.showConfirmDialog(
                        ui, fields, "Save investigation", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                == JOptionPane.OK_OPTION) {
            String title = name.getText().strip();
            try {
                if (store.names().stream().anyMatch(title::equalsIgnoreCase)
                        && JOptionPane.showConfirmDialog(
                                        ui,
                                        "Replace the saved investigation?",
                                        "Save investigation",
                                        JOptionPane.YES_NO_OPTION)
                                != JOptionPane.YES_OPTION) continue;
                store.save(title, views);
                ui.streamStatus("Saved investigation · " + title);
                return;
            } catch (IOException | IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(
                        ui, ex.getMessage(), "Cannot save investigation", JOptionPane.WARNING_MESSAGE);
            }
        }
    }

    static void browse(LogUI ui, JournalBookmarksMenu bookmarks) {
        var store = store();
        try {
            var names = store.names();
            if (names.isEmpty()) {
                JOptionPane.showMessageDialog(ui, "Open a file or bookmark, then use File → Save investigation.");
                return;
            }
            var dialog = new JDialog(ui, "Open investigation", true);
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            var selector = new JComboBox<>(names.toArray(String[]::new));
            selector.getAccessibleContext().setAccessibleName("Investigation");
            var header = new JPanel(new BorderLayout(12, 0));
            header.setBorder(BorderFactory.createEmptyBorder(16, 18, 0, 18));
            var label = new JLabel("Investigation");
            label.setLabelFor(selector);
            header.add(label, BorderLayout.WEST);
            header.add(selector, BorderLayout.CENTER);
            dialog.add(header, BorderLayout.NORTH);
            var preview = new JPanel(new BorderLayout());
            dialog.add(preview, BorderLayout.CENTER);
            selector.addActionListener(e -> {
                preview.removeAll();
                try {
                    var views = store.load((String) selector.getSelectedItem());
                    preview.add(new InvestigationPanel(ui, bookmarks, views));
                } catch (IOException | IllegalArgumentException ex) {
                    preview.add(new JLabel("Cannot read this investigation. Select another one."));
                }
                dialog.pack();
                dialog.setLocationRelativeTo(ui);
            });
            selector.setSelectedIndex(0);
            dialog.getRootPane()
                    .registerKeyboardAction(
                            e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
            dialog.setVisible(true);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(
                    ui, ex.getMessage(), "Cannot list investigations", JOptionPane.WARNING_MESSAGE);
        }
    }

    static List<View> capture(LogUI ui) {
        var result = new ArrayList<View>();
        for (var panel : ui.sourcePanels()) {
            var source = panel.getLogSource();
            var file = source.file();
            if (file == null && source.bookmarkName() == null) continue;
            Kind kind;
            if (file != null) kind = Kind.FILE;
            else if (source.isKubernetes()) kind = Kind.KUBERNETES;
            else if (source.isCloudWatch()) kind = Kind.AWS;
            else if (source.isDocker()) kind = Kind.DOCKER;
            else kind = Kind.SSH;
            String target = file != null ? file.toAbsolutePath().normalize().toString() : source.bookmarkName();
            var layout = source.layout();
            var highlights = panel.getCurrentRuleColorizer().getRules().stream()
                    .map(rule -> new Highlight(
                            rule.getExpression(),
                            rule.getBackgroundColor().getRGB(),
                            rule.getForegroundColor().getRGB()))
                    .toList();
            result.add(new View(
                    kind,
                    target,
                    source.isLive(),
                    panel.getRefineFocusText(),
                    panel.getFindText(),
                    panel.isDetailVisible(),
                    panel.isLogTreeVisible(),
                    panel.detailsPosition(),
                    layout == null ? "" : layout.dialect().name(),
                    layout == null ? "" : layout.pattern(),
                    highlights,
                    panel.columnModes()));
        }
        return result;
    }

    InvestigationPanel(LogUI ui, JournalBookmarksMenu bookmarks, List<View> views) {
        super(new BorderLayout(0, 12));
        setBorder(BorderFactory.createEmptyBorder(18, 18, 14, 18));
        add(new JLabel("Offline preview  ·  Select sources to open. Remote sources will connect."), BorderLayout.NORTH);
        open.getAccessibleContext().setAccessibleDescription("Selected remote sources will connect.");
        var rows = new JPanel(new GridLayout(0, 1, 0, 4));
        var library = new BookmarkLibrary(SettingsManager.getSettingsDirectory().toPath()).entries();
        List<Runnable> actions = new ArrayList<>();
        for (var view : views) {
            var row = new JPanel(new BorderLayout());
            var entry = library.stream()
                    .filter(e -> e.name.equals(view.target())
                            && (view.kind() == Kind.SSH && e.journal != null
                                    || view.kind() == Kind.KUBERNETES && e.kubernetes != null
                                    || view.kind() == Kind.AWS && e.cloudWatch != null
                                    || view.kind() == Kind.DOCKER && e.docker != null))
                    .findFirst()
                    .orElse(null);
            var file = view.kind() == Kind.FILE ? Path.of(view.target()).toFile() : null;
            boolean available = file != null ? file.isFile() && file.canRead() : entry != null;
            String label = view.kind() + "  ·  " + view.target() + (entry == null ? "" : "  ·  " + entry.target);
            var choice = new JCheckBox(label + (available ? "" : "  ·  Unavailable"));
            choice.setEnabled(available);
            choices.add(choice);
            choice.addItemListener(e -> open.setEnabled(choices.stream().anyMatch(JCheckBox::isSelected)));
            row.add(choice, BorderLayout.NORTH);
            var summary = new JLabel("Refine  " + value(view.refine()) + "     Find  " + value(view.find())
                    + "     Details  " + (view.details() ? view.position() : "Hidden"));
            String action = !available
                    ? "Unavailable."
                    : file == null
                            ? "This remote source will connect."
                            : view.follow() ? "Follow new lines." : "Open a snapshot.";
            choice.getAccessibleContext().setAccessibleDescription(action + " " + summary.getText());
            summary.setBorder(BorderFactory.createEmptyBorder(0, 26, 8, 6));
            row.add(summary, BorderLayout.CENTER);
            rows.add(row);
            actions.add(() -> {
                if (!choice.isSelected()) return;
                try {
                    var colors = view.highlights().stream()
                            .map(h -> new ColorRule(
                                    h.expression(),
                                    ExpressionRule.getRule(h.expression()),
                                    new Color(h.background(), true),
                                    new Color(h.foreground(), true)))
                            .toList();
                    if (file != null) {
                        var layout = view.dialect().isEmpty()
                                ? null
                                : JavaLayout.compile(JavaLayout.Dialect.valueOf(view.dialect()), view.pattern());
                        apply(ui.openLogFile(file, view.follow(), layout), view, colors);
                    } else if (entry.kubernetes != null) {
                        apply(bookmarks.connectKubernetes(entry.kubernetes, entry.name), view, colors);
                    } else if (entry.cloudWatch != null) {
                        apply(bookmarks.connectCloudWatch(entry.cloudWatch, entry.name), view, colors);
                    } else if (entry.journal != null) {
                        apply(bookmarks.connect(entry.journal), view, colors);
                    } else {
                        bookmarks.openDocker(entry.docker, panel -> apply(panel, view, colors));
                    }
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(
                            ui, ex.getMessage(), "Cannot open " + view.target(), JOptionPane.WARNING_MESSAGE);
                }
            });
        }
        var content = new JPanel(new BorderLayout());
        content.add(rows, BorderLayout.NORTH);
        var scroll = new JScrollPane(content);
        scroll.setPreferredSize(new Dimension(620, Math.min(360, rows.getPreferredSize().height + 30)));
        add(scroll, BorderLayout.CENTER);
        var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        buttons.add(cancel);
        buttons.add(open);
        open.setEnabled(false);
        open.addActionListener(e -> {
            close();
            actions.forEach(Runnable::run);
        });
        cancel.addActionListener(e -> close());
        add(buttons, BorderLayout.SOUTH);
    }

    private static String value(String text) {
        return text.isBlank() ? "—" : text;
    }

    private void close() {
        if (SwingUtilities.getWindowAncestor(this) instanceof JDialog dialog) dialog.dispose();
    }

    private static void apply(LogPanel panel, View view, List<ColorRule> colors) {
        if (panel == null) return;
        panel.setColumnModes(view.columns());
        panel.setDetailsPosition(view.position());
        if (panel.isDetailVisible() != view.details()) panel.toggleDetailVisible();
        if (panel.isLogTreeVisible() != view.loggers()) panel.toggleLogTreeVisible();
        panel.getCurrentRuleColorizer().setRules(colors);
        panel.setRefineFocusText(view.refine());
        if (!view.find().isBlank() || !panel.getFindText().isBlank()) panel.setFindText(view.find());
    }
}

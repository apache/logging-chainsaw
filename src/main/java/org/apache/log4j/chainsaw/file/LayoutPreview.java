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
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.chainsaw.source.JavaLayoutConfiguration;
import org.apache.log4j.chainsaw.source.TextLogSource;

public final class LayoutPreview extends JPanel {
    public static void configureLive(Component parent, TextLogSource source) {
        var preview = new LayoutPreview();
        String[] actions = {"Apply to new lines", "Cancel"};
        while (source.isRunning()) {
            int choice = JOptionPane.showOptionDialog(
                    parent,
                    preview,
                    "Preview log layout",
                    JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE,
                    null,
                    actions,
                    actions[1]);
            if (choice != 0) return;
            if (preview.hasApproval() && source.isRunning()) {
                source.setLayout(preview.approvedLayout());
                return;
            }
            if (source.isRunning()) JOptionPane.showMessageDialog(parent, "Preview a matching sample first.");
        }
        JOptionPane.showMessageDialog(parent, "The source has stopped. Reopen it to apply a layout.");
    }

    final JComboBox<String> dialect = new JComboBox<>(new String[] {"Log4j 2", "Logback", "JSON Lines", "JSON paths"});
    final JTextField pattern = new JTextField("%d{HH:mm:ss.SSS} [%thread] %-5level %logger - %msg%n", 45);
    final JTextArea samples = new JTextArea(5, 65);
    final DefaultTableModel results = new DefaultTableModel(new String[] {"Raw line", "Parsed fields"}, 0);
    private final JLabel status = new JLabel();
    private JavaLayout approved;
    private boolean approvedJson;
    private String paths = "time=timestamp level=level logger=logger message=message";
    private String previousPattern;

    private final JButton load = new JButton("Import configuration…");

    LayoutPreview() {
        super(new BorderLayout(6, 8));
        JPanel options = new JPanel(new BorderLayout(6, 6));
        JPanel inputs = new JPanel(new BorderLayout(6, 0));
        load.addActionListener(e -> chooseConfiguration());
        inputs.add(load, BorderLayout.WEST);
        inputs.add(dialect, BorderLayout.CENTER);
        options.add(inputs, BorderLayout.WEST);
        options.add(pattern, BorderLayout.CENTER);
        JButton preview = new JButton("Preview");
        preview.addActionListener(e -> preview());
        options.add(preview, BorderLayout.EAST);
        String help =
                "Paste sample lines below. For times without a date, Chainsaw starts with today in the local time zone.";
        JLabel hint = new JLabel(help);
        options.add(hint, BorderLayout.SOUTH);
        add(options, BorderLayout.NORTH);
        JPanel rows = new JPanel(new GridLayout(2, 1, 0, 6));
        rows.add(new JScrollPane(samples));
        JTable table = new JTable(results) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        var renderer = new javax.swing.table.DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", Boolean.TRUE);
        table.setDefaultRenderer(Object.class, renderer);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getColumnModel().getColumn(0).setPreferredWidth(340);
        table.getColumnModel().getColumn(1).setPreferredWidth(450);
        table.setPreferredScrollableViewportSize(new Dimension(790, 105));
        rows.add(new JScrollPane(table));
        add(rows, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        DocumentListener edits = new DocumentListener() {
            public void changedUpdate(DocumentEvent e) {
                resetPreview();
            }

            public void insertUpdate(DocumentEvent e) {
                resetPreview();
            }

            public void removeUpdate(DocumentEvent e) {
                resetPreview();
            }
        };
        pattern.getDocument().addDocumentListener(edits);
        samples.getDocument().addDocumentListener(edits);
        dialect.addActionListener(e -> {
            int index = dialect.getSelectedIndex();
            if (index == 3 && previousPattern == null) {
                previousPattern = pattern.getText();
                pattern.setText(paths);
            } else if (index != 3 && previousPattern != null) {
                paths = pattern.getText();
                pattern.setText(previousPattern);
                previousPattern = null;
            }
            hint.setText(
                    switch (index) {
                        case 2 -> "Paste one JSON object per line. Select JSON paths for custom field names.";
                        case 3 -> "Use dotted paths such as message=body.text. Optional fields include thread, context and exception.";
                        default -> help;
                    });
            pattern.setEnabled(index != 2);
            resetPreview();
        });
        resetPreview();
    }

    private void resetPreview() {
        approved = null;
        approvedJson = false;
        results.setRowCount(0);
        status.setText("Preview a matching header before selecting a source.");
    }

    private void chooseConfiguration() {
        var chooser = new JFileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Log4j 2 or Logback (*.xml, *.properties)", "xml", "properties"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        var file = chooser.getSelectedFile().toPath();
        resetPreview();
        load.setEnabled(false);
        status.setText("Reading layout definitions…");
        new SwingWorker<java.util.List<JavaLayoutConfiguration.Output>, Void>() {
            @Override
            protected java.util.List<JavaLayoutConfiguration.Output> doInBackground() throws Exception {
                return JavaLayoutConfiguration.read(file);
            }

            @Override
            protected void done() {
                load.setEnabled(true);
                if (!isShowing()) return;
                try {
                    var items = get();
                    var choices = items.stream().filter(item -> !item.notice()).toList();
                    String notices = items.stream()
                            .filter(JavaLayoutConfiguration.Output::notice)
                            .map(JavaLayoutConfiguration.Output::problem)
                            .distinct()
                            .collect(java.util.stream.Collectors.joining(". "));
                    if (choices.isEmpty()) {
                        status.setText("No appenders found. " + notices);
                        return;
                    }
                    var selected = (JavaLayoutConfiguration.Output) JOptionPane.showInputDialog(
                            LayoutPreview.this,
                            notices.isEmpty()
                                    ? "Choose an appender to preview."
                                    : notices + ".\nChoose an appender to preview.",
                            "Java logging layouts",
                            JOptionPane.PLAIN_MESSAGE,
                            null,
                            choices.toArray(),
                            choices.getFirst());
                    resetPreview();
                    if (selected != null) select(selected);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException invalid) {
                    status.setText("Cannot read the configuration. Use XML without a DTD or properties up to 1 MiB.");
                }
            }
        }.execute();
    }

    void select(JavaLayoutConfiguration.Output output) {
        resetPreview();
        dialect.setSelectedIndex(output.json() ? 2 : output.dialect() == JavaLayout.Dialect.LOGBACK ? 1 : 0);
        pattern.setText(output.pattern());
        if (!output.problem().isEmpty()) status.setText(output.problem() + ". Enter a pattern manually.");
        else
            status.setText(
                    output.json()
                            ? "Paste one JSON event per line. The source will use automatic detection."
                            : "Paste sample lines to check the imported pattern.");
    }

    boolean hasApproval() {
        return load.isEnabled() && (approved != null || approvedJson);
    }

    record BookmarkLayout(String dialect, String pattern) {}

    private JavaLayout.Dialect selectedDialect() {
        return switch (dialect.getSelectedIndex()) {
            case 0 -> JavaLayout.Dialect.LOG4J2;
            case 1 -> JavaLayout.Dialect.LOGBACK;
            case 3 -> JavaLayout.Dialect.JSON;
            default -> throw new IllegalStateException("Automatic JSON has no pattern.");
        };
    }

    BookmarkLayout bookmarkLayout() {
        if (!hasApproval()) throw new IllegalStateException("Preview a matching sample first.");
        if (approvedJson) return new BookmarkLayout("", "");
        return new BookmarkLayout(selectedDialect().name(), pattern.getText());
    }

    JavaLayout approvedLayout() {
        return approved;
    }

    void preview() {
        resetPreview();
        if (samples.getDocument().getLength() > 32768) {
            status.setText("Use at most 32,768 sample characters.");
            return;
        }
        try {
            boolean json = dialect.getSelectedIndex() == 2;
            String sample = samples.getText();
            if (dialect.getSelectedIndex() >= 2
                    && sample.stripLeading().startsWith("[")
                    && sample.stripTrailing().endsWith("]")) {
                status.setText(
                        "This sample is an array. Paste one JSON object per line without the outer brackets or commas.");
                return;
            }
            JavaLayout layout = json ? null : JavaLayout.compile(selectedDialect(), pattern.getText());
            int matches = 0;
            for (String line : sample.lines().limit(100).toArray(String[]::new)) {
                String fields = json ? JavaLayout.previewJson(line) : layout.preview(line);
                if (fields != null) matches++;
                results.addRow(new Object[] {line, fields == null ? "Raw line" : fields});
            }
            if (matches > 0) {
                approved = layout;
                approvedJson = json;
            }
            status.setText(matches + " matching headers in the first " + results.getRowCount()
                    + " lines. Unmatched text stays readable.");
        } catch (IllegalArgumentException ex) {
            status.setText(ex.getMessage());
        }
    }
}

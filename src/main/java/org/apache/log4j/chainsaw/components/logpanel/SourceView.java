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
package org.apache.log4j.chainsaw.components.logpanel;

import java.awt.BorderLayout;
import java.awt.Font;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.*;

/** Source and launcher choices live only as long as this log tab. */
final class SourceView {
    private Path root;
    private Path launcher;

    static JTextArea details(SourceFrame frame) {
        var text = new JTextArea(
                "Class   " + frame.type + "\nMethod  " + frame.method + "\nFile    " + frame.file + "\nLine    "
                        + (frame.line > 0 ? frame.line : "Unknown"),
                4,
                48);
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, text.getFont().getSize()));
        text.getAccessibleContext().setAccessibleName("Stack frame");
        return text;
    }

    void open(JEditorPane pane) {
        var frame = SourceFrame.atCaret(pane);
        if (frame == null) return;
        var dialog = new JDialog(
                SwingUtilities.getWindowAncestor(pane), "Stack frame", java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        panel.add(new JScrollPane(details(frame)), BorderLayout.NORTH);
        var controls = new JPanel();
        var choose = new JButton("Choose project…");
        var find = new JButton("Find source");
        var status = new JTextField(48);
        status.setEditable(false);
        status.setText(root == null ? "Choose a local project folder to preview Java source." : root.toString());
        find.setEnabled(root != null);
        controls.add(choose);
        controls.add(find);
        var close = new JButton("Close");
        controls.add(close);
        panel.add(status, BorderLayout.CENTER);
        panel.add(controls, BorderLayout.SOUTH);
        close.addActionListener(e -> dialog.dispose());
        choose.addActionListener(e -> {
            var chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(dialog) != JFileChooser.APPROVE_OPTION) return;
            root = chooser.getSelectedFile().toPath();
            find.setEnabled(true);
            find.doClick(0);
        });
        find.addActionListener(e -> {
            Path selected = root;
            choose.setEnabled(false);
            find.setEnabled(false);
            status.setText("Looking in " + selected);
            new SwingWorker<List<Path>, Void>() {
                @Override
                protected List<Path> doInBackground() throws IOException {
                    return frame.find(selected);
                }

                @Override
                protected void done() {
                    if (!dialog.isDisplayable()) return;
                    choose.setEnabled(true);
                    find.setEnabled(true);
                    status.setText(selected.toString());
                    try {
                        var matches = get();
                        if (matches.isEmpty()) {
                            status.setText("No matching Java source in " + selected);
                            return;
                        }
                        Path file = matches.size() == 1
                                ? matches.get(0)
                                : (Path) JOptionPane.showInputDialog(
                                        dialog,
                                        "Choose a source file",
                                        "Multiple matches",
                                        JOptionPane.QUESTION_MESSAGE,
                                        null,
                                        matches.toArray(),
                                        null);
                        if (file != null) preview(dialog, frame, selected, file);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } catch (ExecutionException | IOException ex) {
                        status.setText(
                                "Cannot open source. " + (ex.getCause() == null ? ex : ex.getCause()).getMessage());
                    }
                }
            }.execute();
        });
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(pane);
        dialog.setVisible(true);
    }

    private void preview(JDialog parent, SourceFrame frame, Path selected, Path file) throws IOException {
        var code = new JTextArea(frame.preview(selected, file), 25, 86);
        code.setEditable(false);
        code.setFont(new Font(Font.MONOSPACED, Font.PLAIN, code.getFont().getSize()));
        code.getAccessibleContext().setAccessibleName("Local Java source");
        boolean valid = frame.selectLine(code);
        if (!valid) code.setCaretPosition(0);
        var scroll = new JScrollPane(code);
        SwingUtilities.invokeLater(() -> {
            if (valid) {
                try {
                    var bounds = code.modelToView2D(code.getSelectionStart()).getBounds();
                    bounds.grow(0, 8 * bounds.height);
                    code.scrollRectToVisible(bounds);
                } catch (javax.swing.text.BadLocationException ignored) {
                    // The selected line is still accessible from the caret.
                }
            }
            code.requestFocusInWindow();
        });
        var location = new JTextField(file.toString(), 60);
        location.setEditable(false);
        Object[] message = {
            location,
            "Local HEAD " + SourceFrame.revision(selected) + " · Deployed revision unknown",
            valid
                    ? "Line " + frame.line + " · Local edits may differ from deployed code."
                    : "Line unavailable in this checkout.",
            scroll
        };
        Object[] options = valid ? new Object[] {"Open in IntelliJ IDEA", "Close"} : new Object[] {"Close"};
        int answer = JOptionPane.showOptionDialog(
                parent,
                message,
                "Local source",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,
                null,
                options,
                "Close");
        if (!valid || answer != 0) return;
        if (launcher == null) {
            var chooser = new JFileChooser();
            chooser.setDialogTitle("Select a trusted IntelliJ IDEA launcher executable");
            if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
            var executable = chooser.getSelectedFile().toPath();
            if (!Files.isRegularFile(executable) || !Files.isExecutable(executable))
                throw new IOException("Choose an executable IntelliJ IDEA launcher.");
            launcher = executable.toRealPath();
        }
        try {
            launch(frame, selected, file);
        } catch (IOException error) {
            launcher = null;
            throw error;
        }
    }

    @edu.umd.cs.findbugs.annotations.SuppressFBWarnings(
            value = "COMMAND_INJECTION",
            justification =
                    "User-selected executable, fixed --line, positive integer and verified absolute Java path. No shell.")
    private void launch(SourceFrame frame, Path selected, Path file) throws IOException {
        if (!launcher.equals(launcher.toRealPath()) || !Files.isExecutable(launcher)) {
            launcher = null;
            throw new IOException("Select the IntelliJ executable again.");
        }
        new ProcessBuilder(frame.command(launcher, selected, file))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
                .getOutputStream()
                .close();
    }
}

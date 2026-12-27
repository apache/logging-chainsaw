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

import com.formdev.flatlaf.FlatLaf;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.util.regex.Pattern;
import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.text.StyledEditorKit;

final class TraceNavigation {
    private static final String FIND_HINT = "Find in trace (Enter for next, Shift+Enter for previous)";
    final JToolBar controls = new JToolBar();
    private final JToggleButton cause = new JToggleButton("Fold cause");
    private static final Pattern COMMON = Pattern.compile("[.]{3} [0-9]+ more");
    private final JTextField app = new JTextField(12);
    private final JLabel packageLabel = new JLabel(" Package ");
    private final JEditorPane pane;
    private final JButton source = new JButton("Source");
    private final JToggleButton fold = new JToggleButton("Fold frames");
    private final JTextField find = new JTextField(12);
    private final JLabel result = new JLabel();
    private final JLabel label = new JLabel(" Find ");
    private String trace = "";

    TraceNavigation(JEditorPane pane) {
        this.pane = pane;
        if (UIManager.getLookAndFeel() instanceof FlatLaf) {
            label.setVisible(false);
            packageLabel.setVisible(false);
            find.putClientProperty("JTextField.placeholderText", "Find");
            app.putClientProperty("JTextField.placeholderText", "Package");
            find.setColumns(0);
            app.setColumns(0);
            find.setPreferredSize(new Dimension(90, find.getPreferredSize().height));
            app.setPreferredSize(new Dimension(98, app.getPreferredSize().height));
        }
        label.setLabelFor(find);
        find.getAccessibleContext().setAccessibleName("Find in trace");
        find.setToolTipText(FIND_HINT);
        find.setMaximumSize(new Dimension(180, find.getPreferredSize().height));
        controls.setFloatable(false);
        controls.setLayout(new DetailToolbarLayout());
        cause.setToolTipText("Collapse the cause at the caret. Press again to expand.");
        controls.add(cause);
        controls.add(fold);
        controls.add(label);
        controls.add(find);
        controls.add(result);
        packageLabel.setLabelFor(app);
        app.getAccessibleContext().setAccessibleName("Application package");
        app.setToolTipText("Enter a package such as com.example and press Enter to mark its frames");
        app.setMaximumSize(new Dimension(180, app.getPreferredSize().height));
        controls.add(packageLabel);
        controls.add(app);
        controls.add(source);
        var viewer = new SourceView();
        source.setToolTipText("Place the caret on a stack frame to preview local source");
        source.addActionListener(e -> viewer.open(pane));
        pane.addCaretListener(e -> updateSource());
        app.addActionListener(e -> {
            resetFolds();
            display();
        });
        fold.addActionListener(e -> {
            cause.setEnabled(!fold.isSelected());
            cause.setSelected(false);
            display();
        });
        cause.addActionListener(e -> {
            fold.setSelected(false);
            display();
        });
        find.addActionListener(e -> search(false));
        find.getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"), "previousHit");
        find.getActionMap().put("previousHit", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                search(true);
            }
        });
    }

    void showTrace(String text) {
        trace = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        controls.setVisible(text != null);
        resetFolds();
        if (text != null) {
            pane.setEditorKit(new StyledEditorKit());
            display();
        }
        updateSource();
    }

    void jumpToCause(String message) {
        int header = trace.lastIndexOf("\nCaused by:");
        if (header < 0 || message.isEmpty()) return;
        int start = trace.indexOf(message, header);
        if (start < 0) return;
        if (cause.isSelected() || fold.isSelected()) {
            resetFolds();
            display();
        }
        pane.requestFocusInWindow();
        pane.select(start, start + message.length());
        pane.getCaret().setSelectionVisible(true);
    }

    private void updateSource() {
        source.setEnabled(!trace.isEmpty() && SourceFrame.atCaret(pane) != null);
    }

    private void resetFolds() {
        cause.setEnabled(true);
        fold.setSelected(false);
        cause.setSelected(false);
    }

    private void display() {
        result.setText("");
        find.setToolTipText(FIND_HINT);
        int caret = pane.getCaretPosition();
        pane.setDocument(pane.getEditorKit().createDefaultDocument());
        if (cause.isSelected()) {
            int header = trace.lastIndexOf("\nCaused by:", caret);
            int start = trace.indexOf('\n', header + 1);
            int end = trace.indexOf("\nCaused by:", header + 1);
            if (start >= 0 && start != end) {
                pane.setText(trace.substring(0, start) + "\n    … hidden" + (end < 0 ? "" : trace.substring(end)));
                pane.setCaretPosition(header + 1);
                return;
            }
            cause.setSelected(false);
        }
        if (fold.isSelected()) {
            pane.setText(foldFrames());
        } else {
            pane.setText(trace);
            markPackage((StyledDocument) pane.getDocument());
        }
        pane.setCaretPosition(0);
    }

    private String foldFrames() {
        var out = new StringBuilder();
        int hidden = 0;
        for (var lines = trace.lines().iterator(); lines.hasNext(); ) {
            String line = lines.next();
            String content = line.stripLeading();
            if (content.startsWith("at ") || COMMON.matcher(content).matches()) {
                hidden++;
            } else {
                if (hidden > 0) out.append("    … ").append(hidden).append(" lines hidden\n");
                hidden = 0;
                out.append(line).append('\n');
            }
        }
        if (hidden > 0) out.append("    … ").append(hidden).append(" lines hidden");
        return out.toString();
    }

    private void markPackage(StyledDocument doc) {
        String prefix = app.getText().strip();
        if (prefix.isEmpty()) return;
        var style = new SimpleAttributeSet();
        StyleConstants.setBold(style, true);
        int start = 0;
        for (var lines = trace.lines().iterator(); lines.hasNext(); ) {
            String line = lines.next();
            String frame = line.stripLeading();
            if (frame.startsWith("at ")) {
                int location = frame.indexOf('(');
                int type = Math.max(3, frame.lastIndexOf('/', location) + 1);
                if (frame.startsWith(prefix + ".", type)) {
                    doc.setCharacterAttributes(start, line.length(), style, false);
                }
            }
            start += line.length() + 1;
        }
    }

    private void search(boolean backward) {
        String query = find.getText();
        if (query.isEmpty()) return;
        var matcher = Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(trace);
        int hit = -1;
        int wrap = -1;
        while (matcher.find()) {
            if (backward) {
                wrap = matcher.start();
                if (matcher.end() <= pane.getSelectionStart()) hit = matcher.start();
            } else {
                if (wrap < 0) wrap = matcher.start();
                if (matcher.start() >= pane.getSelectionEnd()) {
                    hit = matcher.start();
                    break;
                }
            }
        }
        if (hit < 0) hit = wrap;
        if (hit < 0) {
            result.setText(" No match");
            find.setToolTipText("No match");
            return;
        }
        if (fold.isSelected() || cause.isSelected()) {
            resetFolds();
            display();
        }
        result.setText("");
        find.setToolTipText(FIND_HINT);
        pane.select(hit, hit + query.length());
        pane.getCaret().setSelectionVisible(true);
    }
}

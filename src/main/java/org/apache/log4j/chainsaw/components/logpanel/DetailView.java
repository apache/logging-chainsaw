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
import java.awt.Color;
import java.awt.Font;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.StyleSheet;
import org.apache.log4j.chainsaw.JTextComponentFormatter;
import org.apache.log4j.chainsaw.layout.EventDetailLayout;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ContextField;
import org.apache.log4j.chainsaw.logevents.JavaStackTrace;

final class DetailView {
    private static final Color DARK_PAPER = new Color(0x181C24);
    private static final StyleSheet LIGHT_SUMMARY = summaryStyles("#192438", "#51617b", "#b22335", "#91530a");
    private static final StyleSheet DARK_SUMMARY = summaryStyles("#ebeff7", "#a8b6ce", "#ff9292", "#ffca76");

    private static StyleSheet summaryStyles(String ink, String muted, String failure, String warning) {
        var styles = new StyleSheet();
        styles.addRule("body { color: " + ink + "; }");
        styles.addRule(".muted { color: " + muted + "; }");
        styles.addRule(".failure { color: " + failure + "; }");
        styles.addRule(".warning { color: " + warning + "; }");
        return styles;
    }

    private final JEditorPane pane;
    private final EventDetailLayout layout;
    private final TraceNavigation navigation;
    private final JToggleButton summary = new JToggleButton("Summary");
    private final JToggleButton stack = new JToggleButton("Stack trace");
    private final JToggleButton original = new JToggleButton("Original");
    private static final java.util.List<String> REQUEST_KEYS = java.util.List.of(
            "trace.id", "traceId", "trace_id", "request.id", "requestId", "request_id", "X-Request-ID");
    private final JButton traceRequest = new JButton("Trace request");
    private String requestKey;
    private final JButton context = new JButton("Context…");
    private final JButton copy = new JButton("Copy trace");
    private ChainsawLoggingEvent event;
    private JavaStackTrace parts;
    private final JButton cause = new JButton();

    JButton causeButton() {
        return cause;
    }

    DetailView(JEditorPane pane, JToolBar toolbar, EventDetailLayout layout, Consumer<String> clipboard) {
        cause.setHorizontalAlignment(SwingConstants.LEADING);
        cause.setMargin(new java.awt.Insets(3, 8, 4, 8));
        cause.setMinimumSize(new java.awt.Dimension(110, cause.getPreferredSize().height));
        cause.getAccessibleContext().setAccessibleName("Jump to root cause");
        cause.putClientProperty("html.disable", Boolean.TRUE);
        this.pane = pane;
        this.layout = layout;
        pane.setEditable(false);
        var group = new ButtonGroup();
        for (var button : new JToggleButton[] {summary, stack, original}) {
            group.add(button);
            toolbar.add(button);
            button.addActionListener(e -> render());
        }
        toolbar.addSeparator();
        toolbar.add(copy);
        copy.addActionListener(e -> clipboard.accept(parts.trace));
        pane.getInputMap().put(KeyStroke.getKeyStroke("F7"), "showTrace");
        pane.getActionMap().put("showTrace", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                if (stack.isEnabled()) stack.doClick(0);
            }
        });
        navigation = new TraceNavigation(pane);
        cause.addActionListener(e -> navigation.jumpToCause(parts.cause));
        showEvent(null);
    }

    void enableContext(
            JToolBar toolbar,
            Consumer<ChainsawLoggingEvent> inspect,
            java.util.function.BiConsumer<ContextField, String> filter) {
        toolbar.add(traceRequest, toolbar.getComponentIndex(copy));
        traceRequest.addActionListener(e -> filter.accept(ContextField.map(requestKey), event.m_mdc.get(requestKey)));
        toolbar.add(context, toolbar.getComponentIndex(copy));
        context.addActionListener(e -> inspect.accept(event));
    }

    JToolBar traceControls() {
        return navigation.controls;
    }

    void showEvent(ChainsawLoggingEvent selected) {
        // A live table refresh must not reset the caret while someone reads or copies a trace.
        if (event == selected && selected != null && !summary.isSelected()) {
            return;
        }
        if (event != selected || selected == null) {
            summary.setSelected(true);
        }
        event = selected;
        requestKey = null;
        if (event != null && event.m_mdc != null) {
            for (String key : REQUEST_KEYS) {
                String id = event.m_mdc.get(key);
                if (id != null && !id.isBlank()) {
                    requestKey = key;
                    break;
                }
            }
        }
        traceRequest.setToolTipText(requestKey == null ? null : "Match " + requestKey + " across sources");
        traceRequest.setVisible(requestKey != null);
        traceRequest.setEnabled(requestKey != null);
        parts = event == null ? null : JavaStackTrace.parse(event);
        original.setEnabled(event != null);
        context.setEnabled(event != null
                && (event.m_ndc != null
                        || !event.contextStack.isEmpty()
                        || (event.m_mdc != null && !event.m_mdc.isEmpty())));
        stack.setEnabled(parts != null && !parts.trace.isEmpty());
        copy.setEnabled(stack.isEnabled());
        render();
    }

    private void render() {
        boolean nested =
                stack.isSelected() && parts != null && !parts.cause.isEmpty() && !parts.cause.equals(parts.original);
        cause.setVisible(nested);
        cause.setText(nested ? "↓  Root cause   " + parts.cause : "");
        cause.setToolTipText(nested ? "Jump to " + parts.cause : null);
        if (!stack.isSelected()) navigation.showTrace(null);
        if (summary.isSelected()) {
            pane.setContentType("text/html");
            pane.setDocument(pane.getEditorKit().createDefaultDocument());
            pane.setText(
                    event == null ? "<html>Select an event to see its details.</html>" : layout.format(event, parts));
            JTextComponentFormatter.applySystemFontAndSize(pane);
            if (UIManager.getLookAndFeel() instanceof FlatLaf) {
                boolean dark = FlatLaf.isLafDark();
                pane.setBackground(dark ? DARK_PAPER : Color.WHITE);
                var document = (HTMLDocument) pane.getDocument();
                document.getStyleSheet().addStyleSheet(dark ? DARK_SUMMARY : LIGHT_SUMMARY);
            }
        } else {
            if (!stack.isSelected()) pane.setEditorKit(JEditorPane.createEditorKitForContentType("text/plain"));
            pane.setFont(new Font(
                    Font.MONOSPACED, Font.PLAIN, UIManager.getFont("Label.font").getSize()));
            if (stack.isSelected()) navigation.showTrace(parts.trace);
            else pane.setText(event.getOriginalMessage());
        }
        String name = summary.isSelected() ? "Event summary" : stack.isSelected() ? "Stack trace" : "Original event";
        pane.getAccessibleContext().setAccessibleName(name);
        pane.setCaretPosition(0);
    }
}

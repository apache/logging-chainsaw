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

import static org.junit.Assert.*;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.apache.log4j.chainsaw.layout.DefaultLayoutFactory;
import org.apache.log4j.chainsaw.layout.EventDetailLayout;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.junit.Test;

public class DetailViewTest {
    @Test
    public void switchesViewsAndCopiesOnlyTheCurrentTrace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var pane = new JEditorPane();
            var toolbar = new JToolBar();
            var layout = new EventDetailLayout();
            layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
            var copied = new AtomicReference<String>();
            var view = new DetailView(pane, toolbar, layout, copied::set);
            var builder = new ChainsawLoggingEventBuilder()
                    .setLogger("orders")
                    .setTimestamp(Instant.now())
                    .setLevel(Level.ERROR);
            String trace = "java.io.IOException: <closed>\n\tat app.Run.main(Run.java:1)";
            String raw = "ERROR app - Failed\n" + trace;
            var failure = builder.setMessage(raw, 12).create();
            layout.setConversionPattern(DefaultLayoutFactory.getFullPatternLayout());
            assertTrue(layout.format(failure).contains("&lt;closed&gt;"));
            layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
            view.showEvent(failure);
            assertEquals("Event summary", pane.getAccessibleContext().getAccessibleName());
            DesktopAccessTest.press(pane, "F7");
            assertEquals("Stack trace", pane.getAccessibleContext().getAccessibleName());
            assertEquals(trace, pane.getText());
            pane.select(0, 7);
            view.showEvent(failure);
            assertEquals("java.io", pane.getSelectedText());
            button(toolbar, "Copy trace").doClick(0);
            assertEquals(trace, copied.get());
            view.showEvent(builder.setMessage(raw + "\nCaused by: java.io.IOException: inner", 12)
                    .create());
            button(toolbar, "Stack trace").doClick(0);
            assertTrue(view.causeButton().isVisible());
            assertTrue(view.causeButton().getText().contains("inner"));
            button(view.traceControls(), "Fold frames").doClick(0);
            view.causeButton().doClick(0);
            assertEquals("java.io.IOException: inner", pane.getSelectedText());
            button(toolbar, "Copy trace").doClick(0);
            assertEquals(trace + "\nCaused by: java.io.IOException: inner", copied.get());
            view.showEvent(builder.setMessage(raw + "\nCaused by: java.io.IOException: " + "x".repeat(500), 12)
                    .create());
            button(toolbar, "Stack trace").doClick(0);
            assertTrue(
                    "Long failures must not push the event table out of view",
                    view.causeButton().getMinimumSize().width <= 240);
            view.showEvent(failure);
            button(toolbar, "Original").doClick(0);
            assertEquals(raw, pane.getText());
            String json = "{\"message\":\"Failed\",\"extra\":\"<html>\"}";
            view.showEvent(builder.setMessage("Failed")
                    .setOriginalJson(json.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .create());
            button(toolbar, "Original").doClick(0);
            assertEquals(json, pane.getText());
            view.showEvent(builder.setMessage("Healthy").create());
            assertTrue(pane.getText().contains("Healthy"));
            button(toolbar, "Original").doClick(0);
            assertEquals("Healthy", pane.getText());
            assertFalse(button(toolbar, "Copy trace").isEnabled());
            assertFalse(button(toolbar, "Stack trace").isEnabled());
            view.showEvent(null);
            assertFalse(button(toolbar, "Original").isEnabled());
            assertFalse(pane.getText().contains("Healthy"));
        });
    }

    private String fixture(String name) throws Exception {
        try (var stream = getClass().getResourceAsStream(name)) {
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).stripTrailing();
        }
    }

    @Test
    public void showsOriginalAndDeepestMainCauseWithoutPromotingSuppressedFailures() throws Exception {
        var layout = new EventDetailLayout();
        layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
        var builder = new ChainsawLoggingEventBuilder()
                .setLogger("shop")
                .setLevel(Level.ERROR)
                .setTimestamp(Instant.now());
        var html = layout.format(
                builder.setMessage("Payment failed\n" + fixture("nested.log")).create());
        assertTrue(html.contains("java.lang.IllegalStateException: order &lt;failed&gt;"));
        assertTrue(html.contains("java.net.SocketTimeoutException: read timed out"));
        assertFalse(html.contains("cleanup socket"));
        var single = layout.format(builder.setMessage(fixture("suppressed.log")).create());
        assertTrue(single.contains("invalid state"));
        assertFalse(single.contains("interrupted"));
    }

    @Test
    public void findsHiddenFramesAndCopiesTheEntireChain() throws Exception {
        String trace = fixture("nested.log");
        SwingUtilities.invokeAndWait(() -> {
            var pane = new JEditorPane();
            var toolbar = new JToolBar();
            var copied = new AtomicReference<String>();
            var layout = new EventDetailLayout();
            layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
            var view = new DetailView(pane, toolbar, layout, copied::set);
            var event = new ChainsawLoggingEventBuilder()
                    .setLogger("shop")
                    .setLevel(Level.ERROR)
                    .setTimestamp(Instant.now())
                    .setMessage(trace)
                    .create();
            view.showEvent(event);
            button(toolbar, "Stack trace").doClick(0);
            pane.setCaretPosition(trace.indexOf("FutureTask"));
            button(view.traceControls(), "Fold cause").doClick(0);
            assertTrue(pane.getText().contains("ExecutionException"));
            assertFalse(pane.getText().contains("FutureTask"));
            assertTrue(pane.getText().contains("Resource.java"));
            assertTrue(pane.getText().contains("Payment.java"));
            button(view.traceControls(), "Fold cause").doClick(0);
            assertEquals(trace, pane.getText());
            button(view.traceControls(), "Fold frames").doClick(0);
            assertTrue(pane.getText().contains("Suppressed:"));
            assertTrue(pane.getText().contains("Caused by: java.net.SocketTimeoutException"));
            assertFalse(pane.getText().contains("Resource.java"));
            button(toolbar, "Copy trace").doClick(0);
            assertEquals(trace, copied.get());
            var find = field(view.traceControls(), "Find in trace");
            find.setText("resource.JAVA");
            find.postActionEvent();
            assertEquals("Resource.java", pane.getSelectedText());
            assertEquals(trace, pane.getText());
            find.setText("more");
            find.postActionEvent();
            int first = pane.getSelectionStart();
            find.postActionEvent();
            assertTrue(pane.getSelectionStart() > first);
            find.setText("missing");
            find.postActionEvent();
            assertTrue(find.getToolTipText().contains("No match"));
            button(toolbar, "Original").doClick(0);
            assertFalse(view.traceControls().isVisible());
            pane.setSize(800, 450);
            assertTrue(
                    "Original must lay out multiple lines",
                    pane.getPreferredSize().height
                            > pane.getFontMetrics(pane.getFont()).getHeight() * 2);
            assertEquals(trace, pane.getText());
        });
    }

    private JTextField field(JToolBar toolbar, String name) {
        for (var c : toolbar.getComponents()) {
            if (c instanceof JTextField && name.equals(c.getAccessibleContext().getAccessibleName()))
                return (JTextField) c;
        }
        throw new AssertionError(name);
    }

    @Test
    public void marksOnlyTheRequestedPackageAndNavigatesTraceLines() throws Exception {
        String trace = fixture("nested.log");
        SwingUtilities.invokeAndWait(() -> {
            var pane = new JEditorPane();
            var toolbar = new JToolBar();
            var layout = new EventDetailLayout();
            layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
            var view = new DetailView(pane, toolbar, layout, ignored -> {});
            view.showEvent(new ChainsawLoggingEventBuilder()
                    .setLogger("shop")
                    .setLevel(Level.ERROR)
                    .setTimestamp(Instant.now())
                    .setMessage(trace)
                    .create());
            button(toolbar, "Stack trace").doClick(0);
            var app = field(view.traceControls(), "Application package");
            app.setText("shop.orders");
            app.postActionEvent();
            var doc = (javax.swing.text.StyledDocument) pane.getDocument();
            for (String file : new String[] {"Checkout.java", "Payment.java", "Resource.java"}) {
                assertTrue(javax.swing.text.StyleConstants.isBold(
                        doc.getCharacterElement(trace.indexOf(file)).getAttributes()));
            }
            assertFalse(javax.swing.text.StyleConstants.isBold(
                    doc.getCharacterElement(trace.indexOf("Proxy.java")).getAttributes()));
            var find = field(view.traceControls(), "Find in trace");
            find.setText("more");
            find.postActionEvent();
            int first = pane.getSelectionStart();
            find.postActionEvent();
            var key = find.getInputMap().get(KeyStroke.getKeyStroke("shift ENTER"));
            find.getActionMap().get(key).actionPerformed(new java.awt.event.ActionEvent(find, 0, ""));
            assertEquals(first, pane.getSelectionStart());
            button(view.traceControls(), "Fold frames").doClick(0);
            button(view.traceControls(), "Fold frames").doClick(0);
            assertEquals(trace, pane.getText());
            button(toolbar, "Original").doClick(0);
            assertEquals(trace, pane.getText());
        });
    }

    private AbstractButton button(JToolBar toolbar, String label) {
        for (var c : toolbar.getComponents()) {
            if (c instanceof AbstractButton && label.equals(((AbstractButton) c).getText())) return (AbstractButton) c;
        }
        throw new AssertionError(label);
    }
}

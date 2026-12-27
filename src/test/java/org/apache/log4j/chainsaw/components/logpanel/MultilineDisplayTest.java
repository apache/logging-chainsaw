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

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Color;
import java.awt.Container;
import javax.swing.*;
import org.apache.log4j.chainsaw.ApplicationPreferenceModel;
import org.apache.log4j.chainsaw.ChainsawColumns;
import org.apache.log4j.chainsaw.ChainsawCyclicBufferTableModel;
import org.apache.log4j.chainsaw.LoggingEventWrapper;
import org.apache.log4j.chainsaw.TableColorizingRenderer;
import org.apache.log4j.chainsaw.color.RuleColorizer;
import org.apache.log4j.chainsaw.layout.DefaultLayoutFactory;
import org.apache.log4j.chainsaw.layout.EventDetailLayout;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.rule.ExpressionRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MultilineDisplayTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void compactRowsShowContinuationsWithoutLosingSearchOrWrap() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var settings = new SettingsManager();
                var config = settings.getGlobalConfiguration();
                var colors = new RuleColorizer();
                var model = new ChainsawCyclicBufferTableModel(5, colors, "display");
                var table = new JTable(model);
                var renderer = new TableColorizingRenderer(
                        settings,
                        colors,
                        model,
                        new LogPanelPreferenceModel(config),
                        new ApplicationPreferenceModel(config),
                        true);
                String raw = "first\r\n\tsecond\nthird";
                var event = new ChainsawLoggingEventBuilder()
                        .setLogger("orders")
                        .setLevel(Level.INFO)
                        .setTimestamp(java.time.Instant.EPOCH)
                        .setMessage(raw)
                        .create();
                var row = new LoggingEventWrapper(event);
                model.isAddRow(row);
                int col = ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1;
                var cell = renderer.getTableCellRendererComponent(table, raw, false, false, 0, col);
                assertTrue(cell instanceof JLabel);
                String expected = "first ↵ second ↵ third";
                assertEquals(expected, ((JLabel) cell).getText());
                assertEquals(table.getRowHeight(), table.getRowHeight(0));
                assertEquals(raw, model.getValueAt(0, col));
                row.evaluateSearchRule(ExpressionRule.getRule("MSG ~= 'second'"));
                renderer.setHighlightSearchMatchText(true);
                var hit = (Container) renderer.getTableCellRendererComponent(table, raw, false, false, 0, col);
                var text = (JTextPane) hit.getComponent(0);
                assertEquals(expected, text.getText());
                assertTrue(javax.swing.text.StyleConstants.isBold(text.getStyledDocument()
                        .getCharacterElement(expected.indexOf("second"))
                        .getAttributes()));
                renderer.setWrapMessage(true);
                var wrapped = (Container) renderer.getTableCellRendererComponent(table, raw, false, false, 0, col);
                // Swing normalizes mixed line endings in its editor document.
                assertEquals(
                        raw.lines().toList(),
                        ((JTextPane) wrapped.getComponent(0)).getText().lines().toList());
                assertTrue(table.getRowHeight(0) > table.getRowHeight());
                assertEquals(raw, event.getOriginalMessage());
            });
        } finally {
            System.setProperty("user.home", original);
        }
    }

    @Test
    public void summarySeparatesTitleFromContinuationAndHidesEmptyMetadata() {
        var layout = new EventDetailLayout();
        layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
        var event = new ChainsawLoggingEventBuilder()
                .setLevel(Level.ERROR)
                .setTimestamp(java.time.Instant.EPOCH)
                .setMessage("Order failed\n<detail>\nAgain")
                .create();
        event.setProperty("SERVICE", "Orders & Shipping");
        var html = layout.format(event);
        assertTrue(html, html.contains("<b>Order failed</b>"));
        assertTrue(html, html.contains("&lt;detail&gt;<br>Again"));
        assertTrue(html, html.indexOf("Orders &amp; Shipping") < html.indexOf("ERROR"));
        assertFalse(html, html.contains("Logger"));
        assertFalse(html, html.contains("null"));
    }

    @Test
    public void summaryUsesThemeSpecificFailureAndMetadataColors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var previous = UIManager.getLookAndFeel();
            try {
                for (var theme : new LookAndFeel[] {new FlatLightLaf(), new FlatDarkLaf()}) {
                    UIManager.setLookAndFeel(theme);
                    var layout = new EventDetailLayout();
                    layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
                    var pane = new JEditorPane();
                    var view = new DetailView(pane, new JToolBar(), layout, ignored -> {});
                    view.showEvent(new ChainsawLoggingEventBuilder()
                            .setLevel(Level.ERROR)
                            .setLogger("shop")
                            .setMessage("Retry failed\njava.lang.IllegalArgumentException: bad value")
                            .create());
                    boolean dark = theme instanceof FlatDarkLaf;
                    var style = ((javax.swing.text.html.HTMLDocument) pane.getDocument()).getStyleSheet();
                    assertEquals(new Color(dark ? 0x181C24 : 0xFFFFFF), pane.getBackground());
                    assertEquals(
                            new Color(dark ? 0xFF9292 : 0xB22335), style.getForeground(style.getRule("b.failure")));
                    assertEquals(
                            new Color(dark ? 0xA8B6CE : 0x51617B), style.getForeground(style.getRule("span.muted")));
                }
            } catch (UnsupportedLookAndFeelException ex) {
                throw new AssertionError(ex);
            } finally {
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException ex) {
                    throw new AssertionError(ex);
                }
            }
        });
    }
}

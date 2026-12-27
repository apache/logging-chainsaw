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
package org.apache.log4j.chainsaw.source;

import static org.junit.Assert.*;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Color;
import java.awt.Container;
import java.util.ArrayList;
import javax.accessibility.AccessibleRole;
import javax.swing.*;
import org.apache.log4j.chainsaw.ApplicationPreferenceModel;
import org.apache.log4j.chainsaw.ChainsawColumns;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.ChainsawCyclicBufferTableModel;
import org.apache.log4j.chainsaw.LoggingEventWrapper;
import org.apache.log4j.chainsaw.TableColorizingRenderer;
import org.apache.log4j.chainsaw.color.RuleColorizer;
import org.apache.log4j.chainsaw.components.elements.sorttable.JSortTable;
import org.apache.log4j.chainsaw.components.logpanel.LogPanelPreferenceModel;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.rule.ExpressionRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EventDisplayTest {
    @Test
    public void hidesOnlyRecognisedHeadersAndKeepsOriginalTextSearchable() {
        for (String prefix : new String[] {
            "INFO example.App - ",
            "10:00:00 [main] WARN example.App : ",
            "2026-12-18 10:00:00 ERROR [main] example.App - ",
            "10:00:00 INFO 123 --- [main] example.App : "
        }) {
            var parser = new TextLogParser("source");
            var rows = new ArrayList<ChainsawLoggingEvent>();
            parser.accept(prefix + "failed - retry: now", rows);
            parser.accept("\tat example.Send.run(Send.java:1)", rows);
            parser.accept("plain - text", rows);
            parser.finish(rows);
            String body = "failed - retry: now\n\tat example.Send.run(Send.java:1)";
            var event = rows.get(0);
            assertEquals(prefix + body, event.m_message);
            assertEquals(body, event.getMessageBody());
            assertTrue(ExpressionRule.getRule("MSG ~= 'example.App'").evaluate(event, null));
            assertEquals("plain - text", rows.get(1).getMessageBody());
            var copy = new ChainsawLoggingEventBuilder().copyFromEvent(event);
            assertEquals(body, copy.create().getMessageBody());
            assertEquals("other", copy.setMessage("other").create().getMessageBody());
        }
    }

    @Test
    public void adjacentHeadersKeepIndependentOffsets() {
        var parser = new TextLogParser("source");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        parser.accept("INFO a - first", rows);
        parser.accept("10:00:00 [main] ERROR example.App -  indented", rows);
        parser.accept("99:99:99 [main] WARN example.App - invalid", rows);
        parser.finish(rows);
        assertEquals("first", rows.get(0).getMessageBody());
        assertEquals(" indented", rows.get(1).getMessageBody());
        assertEquals("99:99:99 [main] WARN example.App - invalid", rows.get(2).getMessageBody());
    }

    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void renderingOnlyResizesRowsWhenTheirHeightChanges() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var settings = new SettingsManager();
                var config = settings.getGlobalConfiguration();
                var colors = new RuleColorizer();
                var model = new ChainsawCyclicBufferTableModel(5, colors, "display");
                var table = new JTable(model) {
                    int resizes;

                    @Override
                    public void setRowHeight(int row, int height) {
                        resizes++;
                        super.setRowHeight(row, height);
                    }
                };
                table.setRowHeight(ChainsawConstants.DEFAULT_ROW_HEIGHT);
                var renderer = new TableColorizingRenderer(
                        settings,
                        colors,
                        model,
                        new LogPanelPreferenceModel(config),
                        new ApplicationPreferenceModel(config),
                        true);
                int message = ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1;
                String text = "first\nsecond\nthird";
                model.isAddRow(new LoggingEventWrapper(new ChainsawLoggingEventBuilder()
                        .setLogger("test")
                        .setLevel(org.apache.log4j.chainsaw.logevents.Level.INFO)
                        .setTimestamp(java.time.Instant.EPOCH)
                        .setMessage(text)
                        .create()));
                renderer.getTableCellRendererComponent(table, text, false, false, 0, message);
                assertEquals("unchanged height must not trigger another paint", 0, table.resizes);

                renderer.setWrapMessage(true);
                renderer.getTableCellRendererComponent(table, text, false, false, 0, message);
                assertTrue(table.getRowHeight(0) > table.getRowHeight());
                assertEquals(1, table.resizes);
                renderer.setWrapMessage(false);
                renderer.getTableCellRendererComponent(table, text, false, false, 0, message);
                assertEquals(table.getRowHeight(), table.getRowHeight(0));
                assertEquals(2, table.resizes);
            });
        } finally {
            System.setProperty("user.home", original);
        }
    }

    @Test
    public void tableShowsBodyAndEmphasizesOnlyTheLevelForDefaultWarnings() throws Exception {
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
                var parser = new TextLogParser("source");
                var events = new ArrayList<ChainsawLoggingEvent>();
                String raw = "10:00:00 [main] WARN example.App - retrying";
                parser.accept(raw, events);
                parser.finish(events);
                var row = new LoggingEventWrapper(events.get(0));
                model.isAddRow(row);
                int message = ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1;
                int level = ChainsawColumns.INDEX_LEVEL_COL_NAME - 1;
                var cell = (Container) renderer.getTableCellRendererComponent(table, raw, false, false, 0, message);
                table.getColumnModel().getColumn(message).setCellRenderer(renderer);
                var accessible =
                        table.getAccessibleContext().getAccessibleChild(message).getAccessibleContext();
                assertEquals(AccessibleRole.LABEL, accessible.getAccessibleRole());
                assertEquals("retrying", accessible.getAccessibleName());
                table.changeSelection(0, message, false, false);
                table.getActionMap()
                        .get("selectNextColumn")
                        .actionPerformed(new java.awt.event.ActionEvent(table, 0, ""));
                assertEquals(message + 1, table.getSelectedColumn());
                int marker = ChainsawColumns.INDEX_LOG4J_MARKER_COL_NAME - 1;
                String literal = "<html><b>literal</b>";
                var plain = renderer.getTableCellRendererComponent(table, literal, false, false, 0, marker);
                assertEquals(literal, plain.getAccessibleContext().getAccessibleName());
                assertNull(((JLabel) plain).getClientProperty("html"));
                assertEquals("retrying", accessible.getAccessibleName());
                assertEquals(raw, model.getValueAt(0, message));
                assertEquals(table.getBackground(), cell.getBackground());
                Color normal = cell.getBackground();
                var severity = renderer.getTableCellRendererComponent(table, "WARN", false, false, 0, level);
                assertNotEquals(normal, severity.getBackground());
                assertTrue(severity.getFont().isBold());
                row.updateColorRuleColors(Color.MAGENTA, Color.WHITE);
                var custom = renderer.getTableCellRendererComponent(table, raw, false, false, 0, message);
                assertEquals(Color.MAGENTA, custom.getBackground());
                assertFalse(custom.getFont().isBold());
                renderer.setWrapMessage(true);
                var wrapped =
                        (Container) renderer.getTableCellRendererComponent(table, "one\ntwo", false, false, 0, marker);
                assertEquals("one\ntwo", ((JTextPane) wrapped.getComponent(0)).getText());
                renderer.setWrapMessage(false);
                renderer.setHighlightSearchMatchText(true);
                row.evaluateSearchRule(ExpressionRule.getRule("MSG ~= 'retry'"));
                var hit = (Container) renderer.getTableCellRendererComponent(table, raw, false, false, 0, message);
                var doc = ((JTextPane) hit.getComponent(0)).getStyledDocument();
                assertTrue(javax.swing.text.StyleConstants.isBold(
                        doc.getCharacterElement(0).getAttributes()));
                assertFalse(javax.swing.text.StyleConstants.isBold(
                        doc.getCharacterElement(6).getAttributes()));
            });
        } finally {
            System.setProperty("user.home", original);
        }
    }

    @Test
    public void selectionContrastsWithBothStripesInLightAndDark() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var previous = UIManager.getLookAndFeel();
                try {
                    for (LookAndFeel theme : new LookAndFeel[] {new FlatDarkLaf(), new FlatLightLaf()}) {
                        install(theme);
                        checkSelection(theme.getName());
                    }
                } finally {
                    install(previous);
                }
            });
        } finally {
            System.setProperty("user.home", original);
        }
    }

    private static void install(LookAndFeel theme) {
        try {
            UIManager.setLookAndFeel(theme);
        } catch (UnsupportedLookAndFeelException e) {
            throw new AssertionError(e);
        }
    }

    private void checkSelection(String theme) {
        var settings = new SettingsManager();
        var config = settings.getGlobalConfiguration();
        var colors = new RuleColorizer();
        var model = new ChainsawCyclicBufferTableModel(5, colors, "selection");
        var table = new JSortTable(model);
        var renderer = new TableColorizingRenderer(
                settings,
                colors,
                model,
                new LogPanelPreferenceModel(config),
                new ApplicationPreferenceModel(config),
                true);
        var parser = new TextLogParser("source");
        var events = new ArrayList<ChainsawLoggingEvent>();
        parser.accept("INFO app - ready", events);
        parser.accept("WARN app - retry", events);
        parser.finish(events);
        for (var event : events) {
            model.isAddRow(new LoggingEventWrapper(event));
        }
        int message = ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1;
        int level = ChainsawColumns.INDEX_LEVEL_COL_NAME - 1;
        Color even = renderer.getTableCellRendererComponent(table, "ready", false, false, 0, message)
                .getBackground();
        Color odd = renderer.getTableCellRendererComponent(table, "retry", false, false, 1, message)
                .getBackground();
        assertTrue(theme + " row height", table.getRowHeight() >= 29);
        assertTrue(theme + " stripes " + contrast(even, odd), contrast(even, odd) > 1.03 && contrast(even, odd) < 1.20);
        for (int column : new int[] {message, ChainsawColumns.INDEX_TIMESTAMP_COL_NAME - 1}) {
            var cell = renderer.getTableCellRendererComponent(table, "ready", false, false, 0, column);
            assertEquals(java.awt.Font.MONOSPACED, cell.getFont().getFamily());
            var padding = ((JLabel) cell).getInsets();
            if (column == message) assertTrue(padding.left >= 4);
            else
                assertTrue(
                        cell.getFontMetrics(cell.getFont()).stringWidth("09:58:24.797") + padding.left + padding.right
                                <= 100);
        }
        model.getRow(0).evaluateSearchRule(ExpressionRule.getRule("MSG ~= 'ready'"));
        var match = renderer.getTableCellRendererComponent(table, "ready", false, false, 0, message);
        assertNotEquals(even, match.getBackground());
        assertTrue(theme, contrast(match.getBackground(), table.getSelectionBackground()) >= 3);
        assertTrue(theme, contrast(match.getBackground(), match.getForeground()) >= 4.5);
        config.setProperty("searchBackgroundColor", Color.ORANGE);
        config.setProperty("searchForegroundColor", Color.BLACK);
        assertEquals(
                Color.ORANGE,
                renderer.getTableCellRendererComponent(table, "ready", false, false, 0, message)
                        .getBackground());
        config.clearProperty("searchBackgroundColor");
        config.clearProperty("searchForegroundColor");
        for (boolean focus : new boolean[] {false, true}) {
            var selected = renderer.getTableCellRendererComponent(table, "retry", true, focus, 1, message);
            Color fill = selected.getBackground();
            assertTrue(theme + " even " + contrast(fill, even), contrast(fill, even) >= 3);
            assertTrue(theme + " odd " + contrast(fill, odd), contrast(fill, odd) >= 3);
            assertTrue(contrast(fill, selected.getForeground()) >= 7);
            assertEquals(
                    fill,
                    renderer.getTableCellRendererComponent(table, "WARN", true, focus, 1, level)
                            .getBackground());
            model.getRow(1).updateColorRuleColors(Color.MAGENTA, Color.WHITE);
            assertEquals(
                    fill,
                    renderer.getTableCellRendererComponent(table, "retry", true, focus, 1, message)
                            .getBackground());
            assertEquals(
                    Color.MAGENTA,
                    renderer.getTableCellRendererComponent(table, "retry", false, false, 1, message)
                            .getBackground());
        }
    }

    private static double contrast(Color a, Color b) {
        double x = luminance(a) + 0.05;
        double y = luminance(b) + 0.05;
        return Math.max(x, y) / Math.min(x, y);
    }

    private static double luminance(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen()) + 0.0722 * linear(color.getBlue());
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}

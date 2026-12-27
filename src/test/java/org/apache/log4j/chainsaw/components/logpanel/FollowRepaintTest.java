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
import static org.junit.Assume.assumeFalse;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import javax.swing.*;
import org.apache.log4j.chainsaw.ChainsawCyclicBufferTableModel;
import org.apache.log4j.chainsaw.RuleMediator;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FollowRepaintTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;
    private LogPanel panel;
    private JTable table;

    static class Viewport extends JViewport {
        int scrolls;

        @Override
        public void scrollRectToVisible(java.awt.Rectangle rect) {
            scrolls++;
            super.scrollRectToVisible(rect);
        }
    }

    static class Paints extends RepaintManager {
        int thumbnails;

        @Override
        public void addDirtyRegion(JComponent c, int x, int y, int w, int h) {
            if (c instanceof LogPanel.AbstractEventMatchThumbnail && w > 0 && h > 0) thumbnails++;
            super.addDirtyRegion(c, x, y, w, h);
        }
    }

    @Test
    public void followsBurstsWithoutRepaintingEmptyThumbnails() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        var previous = RepaintManager.currentManager((Component) null);
        var paints = new Paints();
        var viewport = new Viewport();
        var counts = new java.util.ArrayList<String>();
        try {
            var file = home.newFile("follow.log");
            SwingUtilities.invokeAndWait(() -> {
                RepaintManager.setCurrentManager(paints);
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                if (!panel.isScrollToBottom()) panel.toggleScrollToBottom();
                table = visible(panel, JTable.class);
                assertNotNull(table);
                var scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
                scrollPane.setViewport(viewport);
                viewport.setView(table);
                var initial = new java.util.ArrayList<ChainsawLoggingEvent>();
                for (int i = 0; i < 100; i++) initial.add(event("start " + i));
                panel.receiveChainsawEventBatch(initial);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                paints.thumbnails = 0;
                for (var c : ui.getStatusBar().getComponents()) {
                    if (c instanceof JLabel)
                        c.addPropertyChangeListener("text", e -> {
                            String text = String.valueOf(e.getNewValue());
                            if (text.startsWith("Filtered/Total:")) counts.add(text);
                        });
                }
                viewport.scrolls = 0;
                for (int i = 0; i < 5; i++) panel.receiveChainsawEventBatch(List.of(event("new " + i)));
                assertEquals("empty thumbnails", 0, paints.thumbnails);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(105, table.getRowCount());
                assertEquals(List.of("Filtered/Total: 105:105"), counts);
                assertEquals(104, table.getSelectedRow());
                assertTrue(table.getVisibleRect().intersects(table.getCellRect(104, 0, true)));
                assertEquals("one scroll per burst", 1, viewport.scrolls);
                panel.receiveChainsawEventBatch(List.of(event("pending")));
                panel.toggleScrollToBottom();
                viewport.scrolls = 0;
                table.setRowSelectionInterval(3, 3);
                panel.receiveChainsawEventBatch(List.of(event("off")));
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(3, table.getSelectedRow());
                assertEquals("a cancelled follow must not scroll", 0, viewport.scrolls);
                paints.thumbnails = 0;
                panel.receiveChainsawEventBatch(List.of(new ChainsawLoggingEventBuilder()
                        .setLogger("test")
                        .setLevel(Level.ERROR)
                        .setTimestamp(Instant.ofEpochMilli(1000))
                        .setMessage("important")
                        .create()));
                assertTrue("draw the first marker", paints.thumbnails > 0);
                paints.thumbnails = 0;
                panel.receiveChainsawEventBatch(List.of(event("more")));
                assertTrue("reposition markers when the table grows", paints.thumbnails > 0);
                paints.thumbnails = 0;
                panel.clearEvents();
                assertTrue("erase the last marker", paints.thumbnails > 0);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("Filtered/Total: 0:0", counts.get(counts.size() - 1));
                assertEquals(-1, table.getSelectedRow());
                assertFalse(java.util.Arrays.stream(ui.getStatusBar().getComponents())
                        .filter(c -> c instanceof JLabel)
                        .map(c -> ((JLabel) c).getText())
                        .anyMatch(text -> text != null && text.matches("[0-9]+")));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                RepaintManager.setCurrentManager(previous);
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    @Test
    public void leavingTheTableEndsKeyboardSelection() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("rolling.log");
            var settings = new SettingsManager();
            settings.getGlobalConfiguration().setProperty("cyclicBufferSize", 4);
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(settings);
                ui.activateViewer();
                ui.openLogFile(file, true);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                if (!panel.isDetailVisible()) panel.toggleDetailVisible();
                if (panel.isScrollToBottom()) panel.toggleScrollToBottom();
                panel.receiveChainsawEventBatch(List.of(event("first"), event("second")));
                table = visible(panel, JTable.class);
                var selection = table.getSelectionModel();
                pressKey(java.awt.event.KeyEvent.VK_F6);
                assertFalse("F6 can be released in another pane", selection.getValueIsAdjusting());
                pressKey(java.awt.event.KeyEvent.VK_DOWN);
                assertTrue(selection.getValueIsAdjusting());
                var lost = new java.awt.event.FocusEvent(table, java.awt.event.FocusEvent.FOCUS_LOST);
                for (var listener : table.getFocusListeners()) listener.focusLost(lost);
                assertFalse(selection.getValueIsAdjusting());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    private void pressKey(int key) {
        var event = new java.awt.event.KeyEvent(
                table, java.awt.event.KeyEvent.KEY_PRESSED, 0, 0, key, java.awt.event.KeyEvent.CHAR_UNDEFINED);
        for (var listener : table.getKeyListeners()) listener.keyPressed(event);
    }

    @Test
    public void rollingHistoryKeepsTheOpenTraceUntilItsEventExpires() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("rolling.log");
            var settings = new SettingsManager();
            settings.getGlobalConfiguration().setProperty("cyclicBufferSize", 4);
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(settings);
                ui.activateViewer();
                ui.openLogFile(file, true);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                if (!panel.isDetailVisible()) panel.toggleDetailVisible();
                if (panel.isScrollToBottom()) panel.toggleScrollToBottom();
                String trace = "java.io.IOException: closed\n\tat app.Run.main(Run.java:1)";
                panel.receiveChainsawEventBatch(
                        List.of(event("old"), error("Failed\n" + trace), event("a"), event("b")));
                table = visible(panel, JTable.class);
                table.setRowSelectionInterval(1, 1);
                var pane = visible(panel, JEditorPane.class);
                DesktopAccessTest.press(pane, "F7");
                assertEquals(trace, pane.getText());
                pane.select(0, 7);
                panel.receiveChainsawEventBatch(List.of(event("c")));
                assertEquals(0, table.getSelectedRow());
                assertEquals("Stack trace", pane.getAccessibleContext().getAccessibleName());
                assertEquals("java.io", pane.getSelectedText());
                panel.receiveChainsawEventBatch(List.of(event("d")));
                assertEquals(-1, table.getSelectedRow());
                assertTrue(pane.getText().contains("Select an event"));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    @Test
    public void rollingHistoryReusesColourAndSearchMarks() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("rolling.log");
            var settings = new SettingsManager();
            settings.getGlobalConfiguration().setProperty("cyclicBufferSize", 4);
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(settings);
                ui.activateViewer();
                ui.openLogFile(file, true);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                panel.receiveChainsawEventBatch(
                        List.of(error("expired"), event("plain"), error("keep"), event("keep match")));
                panel.updateFindRule("MSG ~= 'keep'");
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                table = visible(panel, JTable.class);
                var strip = overview(panel);
                assertNotNull(strip);
                assertEquals(2, strip.primaryList.size());
                assertEquals(2, strip.secondaryList.size());
                var retained = strip.primaryList.getLast();
                panel.receiveChainsawEventBatch(List.of(event("new"), error("latest")));
                assertEquals(
                        List.of(0, 3),
                        strip.primaryList.stream().map(m -> m.rowNum).toList());
                assertEquals(
                        List.of(0, 1),
                        strip.secondaryList.stream().map(m -> m.rowNum).toList());
                assertSame("reuse retained marks", retained, strip.primaryList.getFirst());
                assertEquals(
                        "keep",
                        strip.getEventWrapperAtPosition(0).loggingEventWrapper.getLoggingEvent().m_message);
                strip.dispatchEvent(new MouseEvent(strip, MouseEvent.MOUSE_CLICKED, 0, 0, 1, 0, 1, false));
                assertEquals(0, table.getSelectedRow());

                panel.receiveChainsawEventBatch(
                        List.of(error("discard"), event("b"), error("a"), event("d"), error("c")));
                assertTrue(strip.secondaryList.isEmpty());
                assertEquals(
                        List.of(1, 3),
                        strip.primaryList.stream().map(m -> m.rowNum).toList());
                var model = (ChainsawCyclicBufferTableModel) table.getModel();
                model.fireTableRowsUpdated(1, 1);
                panel.receiveChainsawEventBatch(List.of(event("e")));
                assertEquals(
                        List.of(0, 2),
                        strip.primaryList.stream().map(m -> m.rowNum).toList());
                model.sortColumn(model.findColumn("MESSAGE"), true);
                panel.receiveChainsawEventBatch(List.of(error("z")));
                assertEquals(
                        List.of(0, 3),
                        strip.primaryList.stream().map(m -> m.rowNum).toList());
                panel.clearEvents();
                assertNull(strip.getEventWrapperAtPosition(0));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    private static ChainsawLoggingEvent error(String message) {
        return new ChainsawLoggingEventBuilder()
                .setLogger("test")
                .setLevel(Level.ERROR)
                .setTimestamp(Instant.ofEpochMilli(1000))
                .setMessage(message)
                .create();
    }

    @Test
    public void followLooksUpTimeGapsOnlyOnDemand() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("gaps.log");
            var settings = new SettingsManager();
            settings.getGlobalConfiguration().setProperty("cyclicBufferSize", 4);
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(settings);
                ui.activateViewer();
                ui.openLogFile(file, true);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                settings.getTabSettings(panel.getIdentifier())
                        .setProperty(LogPanelPreferenceModel.THUMBNAIL_BAR_TOOL_TIPS_VISIBLE, true);
                table = visible(panel, JTable.class);
                var strip = gapStrip(panel);
                assertNotNull(strip);
                var pane = SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
                int y = pane.getHeight() / 2;
                assertNull(strip.getEventWrapperAtPosition(y));
                panel.receiveChainsawEventBatch(
                        List.of(event("a", 1000), event("b", 2000), event("c", 2999), event("d", 4000)));
                assertTrue("Follow must not build gap marks", strip.primaryList.isEmpty());
                assertEquals("earlier gap wins a tie", 1, strip.getEventWrapperAtPosition(y).rowNum);
                strip.dispatchEvent(new MouseEvent(strip, MouseEvent.MOUSE_MOVED, 0, 0, 1, y, 0, false));
                assertNotNull(strip.getToolTipText());
                strip.dispatchEvent(new MouseEvent(strip, MouseEvent.MOUSE_CLICKED, 0, 0, 1, y, 1, false));
                assertEquals(1, table.getSelectedRow());

                panel.receiveChainsawEventBatch(List.of(event("e", 4001), event("f", 4002)));
                assertEquals(4, table.getRowCount());
                assertNull(strip.getToolTipText());
                assertEquals(
                        "d",
                        strip.getEventWrapperAtPosition(y).loggingEventWrapper.getLoggingEvent().m_message);
                var model = (ChainsawCyclicBufferTableModel) table.getModel();
                model.sortColumn(model.findColumn("MESSAGE"), false);
                assertNull(strip.getEventWrapperAtPosition(y));
                model.sortColumn(model.findColumn("MESSAGE"), true);
                assertEquals(1, strip.getEventWrapperAtPosition(y).rowNum);
                model.setRuleMediator(new RuleMediator(true));
                assertEquals(0, table.getRowCount());
                assertNull(strip.getEventWrapperAtPosition(y));
                model.setRuleMediator(null);
                assertNotNull(strip.getEventWrapperAtPosition(y));
                panel.clearEvents();
                assertNull(strip.getEventWrapperAtPosition(y));
                assertNull(strip.getToolTipText());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    private static class CountingColor extends Color {
        int outlines;

        CountingColor(int rgb) {
            super(rgb);
        }

        @Override
        public Color darker() {
            outlines++;
            return super.darker();
        }
    }

    @Test
    public void denseOverviewKeepsNavigationButDrawsOnlyVisibleOutlines() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        var original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("dense.log");
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                var events = new java.util.ArrayList<ChainsawLoggingEvent>();
                for (int i = 0; i < 10000; i++) {
                    events.add(new ChainsawLoggingEventBuilder()
                            .setLogger("test")
                            .setLevel(Level.ERROR)
                            .setTimestamp(Instant.ofEpochMilli(1000))
                            .setMessage("error " + i)
                            .create());
                }
                panel.receiveChainsawEventBatch(events);
            });
            drain();
            SwingUtilities.invokeAndWait(() -> {
                var strip = overview(panel);
                assertNotNull(strip);
                assertEquals(10000, strip.primaryList.size());
                var red = new CountingColor(0xff0000);
                var blue = new CountingColor(0x0000ff);
                for (var mark : strip.primaryList) {
                    mark.loggingEventWrapper.updateColorRuleColors(mark.rowNum % 2 == 0 ? red : blue, Color.BLACK);
                }
                table = visible(panel, JTable.class);
                var pane = SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
                int y = strip.getHeight() / 2;
                var middle = strip.getEventWrapperAtPosition(y);
                var image = new BufferedImage(strip.getWidth(), strip.getHeight(), BufferedImage.TYPE_INT_ARGB);
                var g = image.createGraphics();
                try {
                    strip.paint(g);
                } finally {
                    g.dispose();
                }
                assertSame(middle, strip.getEventWrapperAtPosition(y));
                assertEquals(10000, strip.primaryList.size());
                assertTrue(red.outlines + blue.outlines > 0);
                assertTrue(
                        "outlines drawn: " + (red.outlines + blue.outlines),
                        red.outlines + blue.outlines <= pane.getHeight() + 1);
                strip.dispatchEvent(new MouseEvent(strip, MouseEvent.MOUSE_CLICKED, 0, 0, 1, y, 1, false));
                assertEquals(middle.rowNum, table.getSelectedRow());
                panel.clearEvents();
                assertNull(strip.getEventWrapperAtPosition(y));
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    private LogPanel.AbstractEventMatchThumbnail gapStrip(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof LogPanel.AbstractEventMatchThumbnail strip
                    && strip.isShowing()
                    && strip.getLocationOnScreen().x < table.getLocationOnScreen().x) return strip;
            if (child instanceof Container container) {
                var match = gapStrip(container);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static LogPanel.AbstractEventMatchThumbnail overview(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof LogPanel.AbstractEventMatchThumbnail strip
                    && !strip.primaryList.isEmpty()
                    && strip.primaryList.getFirst().loggingEventWrapper.getLoggingEvent().m_level == Level.ERROR)
                return strip;
            if (child instanceof Container container) {
                var match = overview(container);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void drain() throws Exception {
        for (int i = 0; i < 4; i++) SwingUtilities.invokeAndWait(() -> {});
    }

    private static <T> T visible(Container parent, Class<T> type) {
        for (Component child : parent.getComponents()) {
            if (child.isShowing() && type.isInstance(child)) return type.cast(child);
            if (child instanceof Container) {
                T match = visible((Container) child, type);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static ChainsawLoggingEvent event(String message) {
        return event(message, 1000);
    }

    private static ChainsawLoggingEvent event(String message, long timestamp) {
        return new ChainsawLoggingEventBuilder()
                .setLogger("test")
                .setLevel(Level.INFO)
                .setTimestamp(Instant.ofEpochMilli(timestamp))
                .setMessage(message)
                .create();
    }
}

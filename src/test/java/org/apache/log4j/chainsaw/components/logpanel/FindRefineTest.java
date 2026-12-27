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

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FindRefineTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;
    private LogPanel panel;

    @Test
    public void keepsTheFilteredTailInViewWhenShrinking() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("narrow.log");
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                if (!panel.isScrollToBottom()) panel.toggleScrollToBottom();
                var rows = new ArrayList<ChainsawLoggingEvent>();
                for (int i = 0; i < 100; i++) rows.add(event("keep"));
                rows.add(event("discard"));
                panel.receiveChainsawEventBatch(rows);
                panel.setRefineFocusText("MSG ~= 'keep'");
            });
            await(() -> panel.getFilteredEvents().size() == 100);
            SwingUtilities.invokeAndWait(() -> {
                ui.validate();
                JTable table = visible(panel, JTable.class);
                var view = (javax.swing.JViewport) table.getParent();
                int end = table.getCellRect(99, 0, true).y + table.getRowHeight(99);
                view.setExtentSize(new java.awt.Dimension(420, 200));
                view.setViewPosition(new java.awt.Point(35, end - 200));
                table.setRowSelectionInterval(99, 99);
                view.setExtentSize(new java.awt.Dimension(420, 100));
                assertEquals(end, view.getViewRect().y + view.getHeight());
                assertEquals(35, view.getViewPosition().x);
                assertEquals(99, table.getSelectedRow());

                view.setViewPosition(new java.awt.Point(35, 40));
                view.setExtentSize(new java.awt.Dimension(420, 80));
                assertEquals(new java.awt.Point(35, 40), view.getViewPosition());
                panel.setPaused(true);
                view.setViewPosition(new java.awt.Point(35, end - 80));
                view.setExtentSize(new java.awt.Dimension(420, 60));
                assertEquals(end - 80, view.getViewPosition().y);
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
    public void searchControlsFitANarrowWindow() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("narrow.log");
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                ui.setSize(640, 420);
                ui.validate();
            });
            SwingUtilities.invokeAndWait(() -> {
                ui.validate();
                for (String name : List.of("Refine", "Find")) {
                    var editor = (JTextField) control(panel, JLabel.class, name).getLabelFor();
                    assertTrue(editor.getWidth() > 0);
                    assertEquals(name, editor.getWidth(), editor.getVisibleRect().width);
                }
                var history = control(panel, JMenu.class, "History");
                assertTrue(history.getWidth() > 0);
                assertEquals(history.getWidth(), history.getVisibleRect().width);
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
    public void clearingAnExpressionKeepsHistoryAndTheOtherField() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("history.log");
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                panel.receiveChainsawEventBatch(List.of(event("first"), event("second")));
                panel.setRefineFocusText("LEVEL >= INFO");
                panel.setFindText("LEVEL >= INFO");
            });
            await(() -> panel.getFilteredEvents().size() == 2
                    && panel.getFilteredEvents().stream().allMatch(row -> row.isSearchMatch()));
            SwingUtilities.invokeAndWait(() -> {
                var find = control(panel, JLabel.class, "Find");
                var refine = control(panel, JLabel.class, "Refine");
                assertTrue(find.getLabelFor() instanceof JTextField);
                assertTrue(refine.getLabelFor() instanceof JTextField);
                control(panel, JButton.class, "Clear Find").doClick(0);
                assertEquals("", ((JTextField) find.getLabelFor()).getText());
                assertEquals("LEVEL >= INFO", panel.getRefineFocusText());
                var combo = (AutoFilterComboBox)
                        SwingUtilities.getAncestorOfClass(AutoFilterComboBox.class, find.getLabelFor());
                assertTrue(combo.getModelData().contains("LEVEL >= INFO"));
                control(panel, JButton.class, "Clear Refine").doClick(0);
                assertEquals("", panel.getRefineFocusText());
                panel.setFindText("LEVEL >= WARN");
                var history = control(panel, JMenu.class, "History");
                history.doClick(0);
                history.getItem(1).doClick(0);
                history.setPopupMenuVisible(false);
                assertFalse(combo.getModelData().contains("LEVEL >= WARN"));
                assertEquals("LEVEL >= WARN", panel.getFindText());
                ((JTextField) find.getLabelFor()).setText("MSG ~= 'second'");
                assertEquals("MSG ~= 'second'", panel.getFindText());
                assertNotNull(combo.getClientProperty("JTextField.placeholderText"));
                assertNotNull(control(panel, JButton.class, "Find previous"));
                control(panel, JButton.class, "Find next").doClick(0);
            });
            await(() -> !panel.getFilteredEvents().get(0).isSearchMatch()
                    && panel.getFilteredEvents().get(1).isSearchMatch());
            SwingUtilities.invokeAndWait(() -> {
                control(panel, JButton.class, "Clear Find").doClick(0);
            });
            await(() -> panel.getFilteredEvents().size() == 2
                    && panel.getFilteredEvents().stream().noneMatch(row -> row.isSearchMatch()));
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

    private static <T extends javax.swing.JComponent> T control(Container parent, Class<T> type, String name) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)
                    && name.equals(child.getAccessibleContext().getAccessibleName())) return type.cast(child);
            if (child instanceof Container) {
                T match = control((Container) child, type, name);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test
    public void newerSearchWinsAndNewRowsUseBothRules() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("queries.log");
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                List<ChainsawLoggingEvent> rows = new ArrayList<>();
                for (int i = 0; i < 5000; i++) {
                    rows.add(event("old"));
                }
                rows.add(event("new"));
                panel.receiveChainsawEventBatch(rows);
                panel.updateFindRule("MSG ~= 'old'");
                assertFalse(
                        "Find blocked the caller until all matches were applied",
                        panel.getFilteredEvents().get(0).isSearchMatch());
            });
            SwingUtilities.invokeAndWait(() -> {
                panel.setFindText("MSG ~= 'new'");
                panel.receiveChainsawEventBatch(List.of(event("new arrival")));
                panel.setRefineFocusText("MSG ~= 'old'");
                panel.setRefineFocusText("MSG ~= 'new'");
            });
            await(() -> panel.getFilteredEvents().size() == 2
                    && panel.getFilteredEvents().stream()
                            .allMatch(row -> row.isSearchMatch()
                                    && !row.getSearchMatches().isEmpty()));
            SwingUtilities.invokeAndWait(() -> {
                JTable table = visible(panel, JTable.class);
                assertNotNull(table);
                table.setRowSelectionInterval(0, 0);
                panel.findPrevious();
                assertEquals(1, table.getSelectedRow());
                panel.findNext();
                assertEquals(0, table.getSelectedRow());
                panel.setRefineFocusText("LEVEL >=");
            });
            await(() -> invalidRefine(panel));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(2, panel.getFilteredEvents().size());
                panel.updateFindRule("MSG ~= 'old'");
                panel.updateFindRule(null);
            });
            await(() -> panel.getFilteredEvents().size() == 2
                    && panel.getFilteredEvents().stream().noneMatch(row -> row.isSearchMatch()));
            SwingUtilities.invokeAndWait(() -> panel.setRefineFocusText(""));
            await(() -> panel.getFilteredEvents().size() == 5002
                    && panel.getFilteredEvents().stream().noneMatch(row -> row.isSearchMatch()));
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
    public void inspectsContextAndFollowsExactMatchesInAnotherTab() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("context.log");
            var item = new ChainsawLoggingEventBuilder()
                    .copyFromEvent(event("first"))
                    .addMDCEntry("MESSAGE", "001-a/b")
                    .setContextStack(List.of("inner"))
                    .setNDC("outer")
                    .create();
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                if (!panel.isDetailVisible()) panel.toggleDetailVisible();
                if (panel.isScrollToBottom()) panel.toggleScrollToBottom();
                panel.receiveChainsawEventBatch(List.of(item, event("unrelated")));
                visible(panel, JTable.class).setRowSelectionInterval(0, 0);
            });
            await(() -> control(panel, JButton.class, "Context…") != null
                    && control(panel, JButton.class, "Context…").isEnabled());
            SwingUtilities.invokeAndWait(() -> {
                var inspector = panel.contextInspector(item);
                assertEquals(3, inspector.table.getRowCount());
                assertEquals("MDC", inspector.table.getValueAt(0, 0));
                assertEquals("MESSAGE", inspector.table.getValueAt(0, 1));
                assertEquals("001-a/b", inspector.table.getValueAt(0, 2));
                assertEquals("Thread Context stack", inspector.table.getValueAt(1, 0));
                assertEquals("NDC", inspector.table.getValueAt(2, 0));
                inspector.promote.doClick(0);
                JTable events = visible(panel, JTable.class);
                assertEquals(
                        "001-a/b", events.getValueAt(0, events.getColumnModel().getColumnIndex("Context · MESSAGE")));
                inspector.match.doClick(0);
            });
            await(() -> ui.getCurrentLogPanel() != null
                    && ui.getCurrentLogPanel() != panel
                    && ui.getCurrentLogPanel().getFilteredEvents().size() == 1);
            SwingUtilities.invokeAndWait(() -> {
                panel.receiveChainsawEventBatch(List.of(
                        event("unrelated"),
                        new ChainsawLoggingEventBuilder()
                                .copyFromEvent(item)
                                .setMessage("live")
                                .create()));
            });
            await(() -> ui.getCurrentLogPanel().getFilteredEvents().size() == 2);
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
    public void followsARequestAcrossThreeServicesAndClearsIt() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var files = List.of(home.newFile("payments.log"), home.newFile("api.log"), home.newFile("orders.log"));
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
            });
            var sources = new ArrayList<LogPanel>();
            for (var file : files) {
                SwingUtilities.invokeAndWait(() -> ui.openLogFile(file, false));
                await(() -> ui.getCurrentLogPanel() != null
                        && ui.getCurrentLogPanel().getIdentifier().equals(file.getName()));
                SwingUtilities.invokeAndWait(() -> {
                    var tab = ui.getCurrentLogPanel();
                    sources.add(tab);
                    if (!tab.isDetailVisible()) tab.toggleDetailVisible();
                    if (tab.isScrollToBottom()) tab.toggleScrollToBottom();
                    String service = file.getName().split("[.]")[0];
                    tab.receiveChainsawEventBatch(List.of(
                            request(service, service.equals("payments") ? 3 : 2, "001"), request(service, 4, "1")));
                    visible(tab, JTable.class).setRowSelectionInterval(0, 0);
                });
            }
            await(() -> control(sources.getLast(), JButton.class, "Trace request") != null
                    && control(sources.getLast(), JButton.class, "Trace request")
                            .isEnabled());
            SwingUtilities.invokeAndWait(() ->
                    control(sources.getLast(), JButton.class, "Trace request").doClick(0));
            await(() -> ui.getCurrentLogPanel() != null
                    && !sources.contains(ui.getCurrentLogPanel())
                    && ui.getCurrentLogPanel().getFilteredEvents().size() == 3);
            SwingUtilities.invokeAndWait(() -> {
                panel = ui.getCurrentLogPanel();
                sources.getFirst()
                        .receiveChainsawEventBatch(
                                List.of(request("payments", 1, "001"), request("payments", 0, "001")));
            });
            await(() -> panel.getFilteredEvents().size() == 5);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(
                        List.of("payments1", "api2", "orders2", "payments3", "payments0"),
                        panel.getFilteredEvents().stream()
                                .map(row -> row.getLoggingEvent().m_message)
                                .toList());
                JTable table = visible(panel, JTable.class);
                int col = table.convertColumnIndexToView(0);
                assertTrue(((JLabel) table.prepareRenderer(table.getCellRenderer(4, col), 4, col))
                        .getText()
                        .contains("No time"));
                control(panel, JButton.class, "Clear request").doClick(0);
            });
            await(() -> panel.getFilteredEvents().size() == 8);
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

    private static ChainsawLoggingEvent request(String service, int time, String id) {
        var row = new ChainsawLoggingEventBuilder()
                .copyFromEvent(event(service + time))
                .setTimestamp(time == 0 ? null : Instant.ofEpochSecond(time))
                .addMDCEntry("trace.id", id)
                .create();
        row.setProperty("SERVICE", service);
        row.setProperty("SOURCE", service + ".log");
        return row;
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

    private static boolean invalidRefine(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JTextField
                    && "LEVEL >=".equals(((JTextField) child).getText())
                    && ChainsawConstants.INVALID_EXPRESSION_BACKGROUND.equals(child.getBackground())) return true;
            if (child instanceof Container && invalidRefine((Container) child)) return true;
        }
        return false;
    }

    private static ChainsawLoggingEvent event(String message) {
        return new ChainsawLoggingEventBuilder()
                .setLogger("test")
                .setLevel(Level.INFO)
                .setTimestamp(Instant.now())
                .setMessage(message)
                .create();
    }

    private static void await(BooleanSupplier check) throws Exception {
        AtomicBoolean done = new AtomicBoolean();
        for (int i = 0; i < 200; i++) {
            SwingUtilities.invokeAndWait(() -> done.set(check.getAsBoolean()));
            if (done.get()) return;
            Thread.sleep(25);
        }
        fail("Search results did not settle");
    }
}

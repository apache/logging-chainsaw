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

import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.time.Instant;
import java.util.List;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.loggernamepanel.LoggerNameTreePanel;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class LoggerSidebarTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private SettingsManager settings;
    private LogUI ui;
    private LogPanel panel;
    private LoggerNameTreePanel sidebar;
    private String previous;

    @Before
    public void open() throws Exception {
        previous = System.getProperty("user.home");
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        var file = home.newFile("sidebar.log");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        SwingUtilities.invokeAndWait(() -> {
            settings = new SettingsManager();
            ui = new LogUI(settings);
            ui.activateViewer();
            ui.openLogFile(file, false);
        });
        SwingUtilities.invokeAndWait(() -> {
            panel = ui.getCurrentLogPanel();
            sidebar = find(panel, LoggerNameTreePanel.class, null);
            panel.receiveChainsawEventBatch(
                    List.of(event("app", "orders"), event("app.db", "billing"), event("other.app", "orders")));
        });
    }

    @After
    public void close() throws Exception {
        try {
            if (ui != null)
                SwingUtilities.invokeAndWait(() -> {
                    ui.getSources().forEach(r -> r.shutdown());
                    ui.dispose();
                });
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    @Test
    public void previewIsAvailableOnLiveTextSourcesOnly() throws Exception {
        var path = home.newFile("follow.log").toPath();
        var follow = new TextLogSource(path, true, ignored -> {});
        var ssh = TextLogSource.ssh("example.test", "tail -F app.log", ignored -> {});
        var journal = TextLogSource.journal("example.test", "journalctl -f -o json", null, ignored -> {});
        SwingUtilities.invokeAndWait(() -> {
            for (var source : List.of(follow, ssh, journal)) {
                var bar = new SourceBar();
                bar.showSource(source);
                assertEquals(source != journal, find(bar, JButton.class, "Preview layout…") != null);
            }
        });
    }

    @Test
    public void abbreviatedLoggersShowClassFirstAndKeepTheirIdentity() throws Exception {
        String logger = "d.g.t.w.modules.PageRedirectorAction";
        SwingUtilities.invokeAndWait(() -> panel.receiveChainsawEventBatch(
                List.of(event(logger, null), event("o.s.web.PageRedirectorAction", null))));
        SwingUtilities.invokeAndWait(() -> {
            var tree = find(sidebar, JTree.class, "Loggers");
            var search = find(sidebar, JTextField.class, "Find logger");
            search.setText(logger);
            search.postActionEvent();
            var path = tree.getSelectionPath();
            assertEquals(2, path.getPathCount());
            var label = (JLabel) tree.getCellRenderer()
                    .getTreeCellRendererComponent(
                            tree, path.getLastPathComponent(), true, false, true, tree.getRowForPath(path), false);
            assertTrue(label.getText(), label.getText().startsWith("PageRedirectorAction"));
            assertTrue(label.getText().contains("d.g.t.w.modules"));
            assertEquals(
                    logger, find(sidebar, JTextField.class, "Selected logger").getText());
            find(sidebar, JToggleButton.class, "Focus").doClick();
            assertEquals(1, panel.getFilteredEvents().size());
        });
    }

    @Test
    public void dockerDatesFitInTheTimeColumn() throws Exception {
        var docker = TextLogSource.docker("worker", new ProcessBuilder("unused"), ignored -> {});
        SwingUtilities.invokeAndWait(() -> ui.addSource(docker));
        SwingUtilities.invokeAndWait(() -> {
            ui.getTabbedPane().setSelectedIndex(ui.getTabbedPane().indexOfTab(docker.getName()));
            panel = ui.getCurrentLogPanel();
            var row = event("app", null);
            panel.receiveChainsawEventBatch(List.of(row));
            var table = find(panel, JTable.class, null);
            var label = (JLabel) table.prepareRenderer(table.getCellRenderer(0, 0), 0, 0);
            String date = row.m_timestamp
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate()
                    .toString();
            assertTrue(label.getText(), label.getText().startsWith(date + " "));
            assertTrue(label.getPreferredSize().width
                    <= table.getColumnModel().getColumn(0).getWidth());
            settings.getTabSettings(docker.getName()).setProperty("dateFormatPattern", "HH:mm:ss");
            assertEquals(
                    8,
                    ((JLabel) table.prepareRenderer(table.getCellRenderer(0, 0), 0, 0))
                            .getText()
                            .length());
        });
    }

    @Test
    public void emptyColumnsWaitForMetadataAndManualChoicesWin() throws Exception {
        var docker = TextLogSource.docker("worker", new ProcessBuilder("unused"), ignored -> {});
        SwingUtilities.invokeAndWait(() -> ui.addSource(docker));
        SwingUtilities.invokeAndWait(() -> {
            ui.getTabbedPane().setSelectedIndex(ui.getTabbedPane().indexOfTab(docker.getName()));
            panel = ui.getCurrentLogPanel();
            panel.receiveChainsawEventBatch(List.of(event("  ", null)));
            var table = find(panel, JTable.class, null);
            assertFalse(panel.isLogTreeVisible());
            assertEquals(List.of("TIMESTAMP", "LEVEL", "MESSAGE"), columns(table));
            panel.receiveChainsawEventBatch(List.of(event("app", "orders")));
            assertTrue(panel.isLogTreeVisible());
            assertEquals(List.of("TIMESTAMP", "SERVICE", "LEVEL", "LOGGER", "MESSAGE"), columns(table));
            panel.toggleLogTreeVisible();
            panel.receiveChainsawEventBatch(List.of(event("billing", "orders")));
            assertFalse(panel.isLogTreeVisible());
            table.setRowSelectionInterval(0, 0);
            panel.toggleMarker();
            assertTrue(columns(table).contains("MARKER"));
            assertEquals("MESSAGE", columns(table).getLast());
        });
    }

    private static List<String> columns(JTable table) {
        return java.util.stream.IntStream.range(0, table.getColumnCount())
                .mapToObj(table::getColumnName)
                .toList();
    }

    @Test
    public void chooseColumnsAndKeepChoicesAcrossReopen() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String name = panel.getIdentifier();
            var model = new LogPanelPreferenceModel(settings.getTabSettings(name));
            var prefs = new LogPanelPreferencePanel(settings, name, model);
            var choices = prefs.new ColumnSelectorPanel();
            var logger = find(choices, JComboBox.class, "Logger");
            var id = find(choices, JComboBox.class, "ID");
            assertNotNull(logger);
            assertNotNull(id);
            logger.setSelectedIndex(2);
            id.setSelectedIndex(1);
            var table = find(panel, JTable.class, null);
            assertFalse(columns(table).contains("LOGGER"));
            assertTrue(columns(table).contains("ID"));
            panel.receiveChainsawEventBatch(List.of(event("new.logger", "orders")));
            assertFalse(columns(table).contains("LOGGER"));
            ui.closeTab(panel);
            ui.openLogFile(new java.io.File(home.getRoot(), "sidebar.log"), false);
        });
        SwingUtilities.invokeAndWait(() -> {
            panel = ui.getCurrentLogPanel();
            panel.receiveChainsawEventBatch(List.of(event("new.logger", "orders")));
            var table = find(panel, JTable.class, null);
            assertFalse(columns(table).contains("LOGGER"));
            assertTrue(columns(table).contains("ID"));
        });
    }

    @Test
    public void dockerKeepsUnnamedRowsOutsideTheLoggerTree() throws Exception {
        var docker = TextLogSource.docker("api-1", new ProcessBuilder("unused"), ignored -> {});
        SwingUtilities.invokeAndWait(() -> {
            assertNull(find(panel, JButton.class, "Preview layout…"));
            ui.addSource(docker);
        });
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            tabs.setSelectedIndex(tabs.indexOfTab(docker.getName()));
            panel = ui.getCurrentLogPanel();
            sidebar = find(panel, LoggerNameTreePanel.class, null);
            assertNotNull(find(panel, JButton.class, "Preview layout…"));
            panel.receiveChainsawEventBatch(List.of(event("", null), event("orders.Api", null)));
        });
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(2, panel.getFilteredEvents().size());
            var model = sidebar.getLoggerTree().getModel();
            assertEquals(1, model.getChildCount(model.getRoot()));
            assertEquals("orders", model.getChild(model.getRoot(), 0).toString());
        });
    }

    @Test
    public void focusAndHideRespectLoggerBoundaries() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            sidebar.setFocusOn("app");
            assertEquals(2, panel.getFilteredEvents().size());
            var focus = find(sidebar, JToggleButton.class, "Focus");
            var hide = find(sidebar, JToggleButton.class, "Hide");
            assertNotNull(focus);
            assertNotNull(hide);
            assertNotNull(find(sidebar, JMenu.class, "Filters"));
            focus.doClick(0);
            assertEquals(3, panel.getFilteredEvents().size());
            hide.doClick(0);
            assertEquals(1, panel.getFilteredEvents().size());
            assertEquals("other.app", panel.getFilteredEvents().get(0).getLoggingEvent().m_logger);
            hide.doClick(0);
            assertEquals(3, panel.getFilteredEvents().size());
        });
    }

    @Test
    public void serviceAndLoggerFiltersCombineAcrossIncomingBatches() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var services = find(sidebar, JComboBox.class, "Service");
            assertNotNull("Service selector", services);
            assertEquals(3, services.getItemCount());
            panel.setRefineFocusText("LEVEL >= INFO");
            services.setSelectedItem("orders");
            assertEquals(2, panel.getFilteredEvents().size());
            sidebar.setFocusOn("app");
            assertEquals(1, panel.getFilteredEvents().size());
            panel.receiveChainsawEventBatch(
                    List.of(event("app.db", "orders"), event("app", "billing"), event("app", null)));
            assertEquals(2, panel.getFilteredEvents().size());
            services.setSelectedIndex(0);
            assertEquals(5, panel.getFilteredEvents().size());
            assertEquals("LEVEL >= INFO", panel.getRefineFocusText());
            services.setSelectedItem("orders");
            panel.clearEvents();
            panel.receiveChainsawEventBatch(List.of(event("app", null)));
            assertFalse(services.isShowing());
            assertEquals(1, panel.getFilteredEvents().size());
        });
    }

    @Test
    public void hidingTheFocusedLoggerReleasesFocus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            sidebar.setFocusOn("app");
            find(sidebar, JToggleButton.class, "Hide").doClick(0);
            assertFalse(find(sidebar, JToggleButton.class, "Focus").isSelected());
            assertEquals(1, panel.getFilteredEvents().size());
        });
    }

    @Test
    public void preservesLoggerFocusAfterClearingHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            sidebar.setFocusOn("app");
            panel.clearEvents();
            panel.receiveChainsawEventBatch(List.of(event("app", "orders"), event("other", "billing")));
        });
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(find(sidebar, JToggleButton.class, "Focus").isSelected());
            assertEquals(1, panel.getFilteredEvents().size());
        });
    }

    @Test
    public void actionsNeedALoggerAndSuggestionsStayBounded() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(find(sidebar, JToggleButton.class, "Focus").isEnabled());
            assertFalse(find(sidebar, JToggleButton.class, "Hide").isEnabled());
            var services = find(sidebar, JComboBox.class, "Service");
            var batch = new java.util.ArrayList<ChainsawLoggingEvent>();
            for (int i = 0; i < 150; i++) batch.add(event("app", "unit-" + i));
            panel.receiveChainsawEventBatch(batch);
            assertEquals(129, services.getItemCount());
            assertTrue(services.isEditable());
            services.setSelectedItem("unit-149");
            assertEquals(1, panel.getFilteredEvents().size());
            services.setSelectedItem("");
            assertEquals(153, panel.getFilteredEvents().size());
        });
    }

    @Test
    public void findsCollapsedLoggersWithoutApplyingFilters() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var tree = find(sidebar, JTree.class, "Loggers");
            var search = find(sidebar, JTextField.class, "Find logger");
            assertNotNull("Find logger", search);
            assertTrue(tree.getRowHeight() >= 24);
            tree.clearSelection();
            tree.collapseRow(0);
            panel.setRefineFocusText("LEVEL >= INFO");
            var services = find(sidebar, JComboBox.class, "Service");
            services.setSelectedItem("orders");
            search.setText("APP");
            search.postActionEvent();
            assertEquals("app", tree.getLastSelectedPathComponent().toString());
            search.postActionEvent();
            assertEquals(
                    "other",
                    tree.getSelectionPath()
                            .getParentPath()
                            .getLastPathComponent()
                            .toString());
            search.postActionEvent();
            assertEquals(2, tree.getSelectionPath().getPathCount());
            search.setText("app.db");
            search.postActionEvent();
            var hit = tree.getSelectionPath();
            assertEquals("db", hit.getLastPathComponent().toString());
            assertTrue(tree.isVisible(hit));
            var selected = find(sidebar, JTextField.class, "Selected logger");
            assertNotNull("Copyable logger path", selected);
            assertFalse(selected.isEditable());
            assertEquals("app.db", selected.getText());
            search.setText("absent");
            search.postActionEvent();
            assertEquals(hit, tree.getSelectionPath());
            assertTrue(search.getToolTipText().contains("No match"));
            search.setText("");
            assertNull(search.getClientProperty("JComponent.outline"));
            assertEquals("app.db", selected.getText());
            assertEquals("orders", services.getSelectedItem());
            assertEquals("LEVEL >= INFO", panel.getRefineFocusText());
            assertEquals(2, panel.getFilteredEvents().size());
        });
    }

    private static ChainsawLoggingEvent event(String logger, String service) {
        var row = new ChainsawLoggingEventBuilder()
                .setLogger(logger)
                .setTimestamp(Instant.now())
                .setLevel(Level.INFO)
                .setMessage("ready")
                .create();
        if (service != null) row.setProperty("SERVICE", service);
        return row;
    }

    private static <T> T find(Container owner, Class<T> type, String name) {
        for (var c : owner.getComponents()) {
            if (type.isInstance(c)
                    && (name == null || name.equals(c.getAccessibleContext().getAccessibleName()))) return type.cast(c);
            if (c instanceof Container) {
                T match = find((Container) c, type, name);
                if (match != null) return match;
            }
        }
        return null;
    }
}

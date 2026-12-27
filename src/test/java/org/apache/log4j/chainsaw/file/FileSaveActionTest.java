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

import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import javax.swing.JFileChooser;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FileSaveActionTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;

    @Test
    public void cancelKeepsExistingFileAndSaveExportsVisibleRowsOnly() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Path source = home.newFile("source.log").toPath();
        Files.writeString(source, "INFO app - hidden\nWARN app - slow\nERROR app - failed\n");
        Path existing = home.newFile("existing.xml").toPath();
        Files.writeString(existing, "original");
        String originalHome = System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(source.toFile(), false);
            });
            expect("INFO app - hidden", "WARN app - slow", "ERROR app - failed");
            String[] label = new String[1];
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, ui.getTabbedPane().indexOfTab("Zeroconf"));
                label[0] = ui.getCurrentLogPanel()
                        .getFilteredEvents()
                        .get(0)
                        .getLoggingEvent()
                        .getProperty("SOURCE");
                ui.createCustomExpressionLogPanel("PROP.SOURCE == '" + label[0] + "'");
            });
            SwingUtilities.invokeAndWait(
                    () -> assertNull(ui.getCurrentLogPanel().getLogSource()));
            expect("INFO app - hidden", "WARN app - slow", "ERROR app - failed");
            SwingUtilities.invokeAndWait(() -> {
                JTable table = findTable(ui.getCurrentLogPanel(), 3);
                assertNotNull(table);
                assertEquals(
                        label[0], table.getValueAt(0, table.getColumnModel().getColumnIndex("SOURCE")));
                ui.getCurrentLogPanel().setRefineFocusText("LEVEL >= WARN");
            });
            expect("WARN app - slow", "ERROR app - failed");
            SwingUtilities.invokeAndWait(() -> save(existing, JFileChooser.CANCEL_OPTION));
            assertEquals("original", Files.readString(existing));
            for (String name : List.of("visible.xml", "visible.zip")) {
                Path target = home.getRoot().toPath().resolve(name);
                SwingUtilities.invokeAndWait(() -> {
                    FileMenu menu = (FileMenu) ui.getJMenuBar().getMenu(0);
                    assertTrue(menu.getFileSaveAction().isEnabled());
                    save(
                            name.endsWith(".xml") ? target.resolveSibling("visible") : target,
                            JFileChooser.APPROVE_OPTION);
                });
                for (int i = 0; i < 100 && !Files.exists(target); i++) {
                    Thread.sleep(50);
                }
                assertTrue(Files.exists(target));
                SwingUtilities.invokeAndWait(() -> FileMenu.chooseFile(ui, false, new JFileChooser() {
                    @Override
                    public int showOpenDialog(Component parent) {
                        setSelectedFile(target.toFile());
                        return APPROVE_OPTION;
                    }
                }));
                SwingUtilities.invokeAndWait(
                        () -> assertEquals(name, ui.getCurrentLogPanel().getIdentifier()));
                expect("WARN app - slow", "ERROR app - failed");
                SwingUtilities.invokeAndWait(() -> {
                    JTable table = findTable(ui.getCurrentLogPanel(), 2);
                    assertNotNull(table);
                    int column = table.getColumnModel().getColumnIndex("SOURCE");
                    assertEquals(label[0], table.getValueAt(0, column));
                    assertEquals(label[0], table.getValueAt(1, column));
                });
            }
        } finally {
            System.setProperty("user.home", originalHome);
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
        }
    }

    private static JTable findTable(Container parent, int rows) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JTable && ((JTable) child).getRowCount() == rows) return (JTable) child;
            if (child instanceof Container) {
                JTable nested = findTable((Container) child, rows);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private void save(Path path, int result) {
        JFileChooser chooser = new JFileChooser() {
            @Override
            public int showSaveDialog(Component parent) {
                setSelectedFile(path.toFile());
                return result;
            }
        };
        new FileSaveAction(ui, chooser).actionPerformed(null);
    }

    private void expect(String... messages) throws Exception {
        for (int i = 0; i < 100; i++) {
            boolean[] match = {false};
            SwingUtilities.invokeAndWait(() -> match[0] = ui.getCurrentLogPanel().getFilteredEvents().stream()
                    .map(row -> row.getLoggingEvent().m_message)
                    .collect(Collectors.toList())
                    .equals(List.of(messages)));
            if (match[0]) {
                return;
            }
            Thread.sleep(50);
        }
        fail("Expected " + List.of(messages));
    }
}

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
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.file.Files;
import javax.swing.*;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CloseTabTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;
    private SettingsManager settings;
    private String previous;

    @org.junit.Before
    public void start() throws Exception {
        previous = System.getProperty("user.home");
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        SwingUtilities.invokeAndWait(() -> {
            settings = new SettingsManager();
            ui = new LogUI(settings);
            ui.activateViewer();
        });
    }

    @org.junit.After
    public void finish() throws Exception {
        if (ui != null)
            SwingUtilities.invokeAndWait(() -> {
                ui.getSources().forEach(TextLogSource::shutdown);
                ui.dispose();
            });
        System.setProperty("user.home", previous);
    }

    private JMenuItem closeAction() {
        for (var item : ui.getJMenuBar().getMenu(0).getMenuComponents()) {
            if (item instanceof JMenuItem action && "Close Tab".equals(action.getText())) return action;
        }
        throw new AssertionError("Missing File > Close Tab");
    }

    private void follow(String name) throws Exception {
        var file = new File(home.getRoot(), name);
        Files.writeString(file.toPath(), "INFO api - ready\n");
        SwingUtilities.invokeAndWait(() -> ui.openLogFile(file, true));
        SwingUtilities.invokeAndWait(() -> {});
    }

    @Test
    public void closeStopsOnlyTheSelectedReaderAndAllowsReopening() throws Exception {
        var global = settings.getGlobalConfiguration();
        var event = org.apache.commons.configuration2.event.ConfigurationEvent.ANY;
        int listeners = global.getEventListeners(event).size();
        follow("one.log");
        follow("two.log");
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            var first = ui.getSources().getFirst();
            var second = ui.getCurrentLogPanel().getLogSource();
            var close = closeAction();
            assertEquals(
                    KeyStroke.getKeyStroke(
                            KeyEvent.VK_W, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),
                    close.getAccelerator());
            close.doClick(0);
            assertFalse(second.isRunning());
            assertTrue(first.isRunning());
            assertEquals(1, ui.getSources().size());
            assertEquals(-1, tabs.indexOfTab("two.log"));
        });
        follow("two.log");
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("two.log", ui.getCurrentLogPanel().getIdentifier());
            closeAction().doClick(0);
            ui.getTabbedPane().setSelectedIndex(ui.getTabbedPane().indexOfTab("one.log"));
            closeAction().doClick(0);
            assertTrue(ui.getSources().isEmpty());
            assertEquals(1, ui.getTabbedPane().getTabCount());
            assertEquals("Start", ui.getTabbedPane().getTitleAt(0));
            assertFalse(closeAction().isEnabled());
            assertEquals(listeners, global.getEventListeners(event).size());
        });
    }

    @Test
    public void backgroundCloseTargetsItsOwnReader() throws Exception {
        follow("one.log");
        follow("two.log");
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            var first = ui.getSources().getFirst();
            var current = ui.getCurrentLogPanel();
            var header = (Container) tabs.getTabComponentAt(tabs.indexOfTab("one.log"));
            assertNotNull(header);
            for (var c : header.getComponents()) {
                if (c instanceof JButton button) {
                    assertEquals("Close one.log", button.getAccessibleContext().getAccessibleName());
                    button.setSize(button.getPreferredSize());
                    var manager = ToolTipManager.sharedInstance();
                    manager.mouseEntered(new java.awt.event.MouseEvent(
                            button, java.awt.event.MouseEvent.MOUSE_ENTERED, 0, 0, 1, 1, 0, false));
                    assertTrue(java.util.Arrays.asList(button.getMouseMotionListeners())
                            .contains(manager));
                    button.doClick(0);
                    assertFalse(java.util.Arrays.asList(button.getMouseMotionListeners())
                            .contains(manager));
                }
            }
            assertFalse(first.isRunning());
            assertSame(current, ui.getCurrentLogPanel());
            assertTrue(current.getLogSource().isRunning());
        });
    }

    @Test
    public void closingInvestigationAndDiagnosticsLeavesInputRunning() throws Exception {
        follow("input.log");
        SwingUtilities.invokeAndWait(() -> {
            var input = ui.getCurrentLogPanel();
            ui.createCustomExpressionLogPanel("LEVEL >= INFO");
            var tabs = ui.getTabbedPane();
            tabs.setSelectedIndex(tabs.indexOfTab("LEVEL >= INFO"));
            closeAction().doClick(0);
            assertEquals(-1, tabs.indexOfTab("LEVEL >= INFO"));
            ui.showChainsawLogs();
            var previousLogs = ui.getCurrentLogPanel();
            closeAction().doClick(0);
            ui.showChainsawLogs();
            assertNotSame(previousLogs, ui.getCurrentLogPanel());
            closeAction().doClick(0);
            assertTrue(input.getLogSource().isRunning());
            input.undock();
            var frame = java.util.Arrays.stream(java.awt.Frame.getFrames())
                    .filter(f -> f.isShowing() && "input.log".equals(f.getTitle()))
                    .findFirst()
                    .orElseThrow();
            assertNotNull(frame);
            frame.dispatchEvent(new java.awt.event.WindowEvent(frame, java.awt.event.WindowEvent.WINDOW_CLOSING));
            assertFalse(input.getLogSource().isRunning());
            assertTrue(input.snapshotEvents().isEmpty());
            assertFalse(frame.isDisplayable());
        });
    }
}

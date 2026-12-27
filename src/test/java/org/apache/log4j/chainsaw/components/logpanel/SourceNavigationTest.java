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

public class SourceNavigationTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;

    @Test
    public void switchesBetweenExistingTabsWithoutRestartingSources() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        File orders = new File(home.newFolder("orders"), "service.log");
        File billing = new File(home.newFolder("billing"), "service.log");
        Files.writeString(orders.toPath(), "INFO orders - paid\n");
        Files.writeString(billing.toPath(), "INFO billing - charged\n");
        String previous = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(orders, false);
                ui.openLogFile(billing, true);
            });
            SwingUtilities.invokeAndWait(() -> {
                var second = ui.getCurrentLogPanel();
                second.setFindText("MSG ~= 'charged'");
                var ssh = TextLogSource.ssh(
                        "example.test",
                        "journalctl -u checks.service -f --grep private-token",
                        home.getRoot().toPath().resolve("private-key"),
                        ignored -> {});
                ui.addSource(ssh);
                var menu = sources(second);
                assertNotNull("Open sources menu", menu);
                var shortcut = KeyStroke.getKeyStroke(
                        KeyEvent.VK_L, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
                var key = menu.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(shortcut);
                assertNotNull("Open sources shortcut", key);
                menu.getActionMap().get(key).actionPerformed(null);
                assertTrue(menu.isPopupMenuVisible());
                assertEquals(3, menu.getItemCount());
                assertTrue(menu.getItem(0).getText().contains("orders/service.log"));
                assertTrue(menu.getItem(1).getText().contains("billing/service.log"));
                assertTrue(menu.getItem(0).getText().contains("File · "));
                assertTrue(menu.getItem(1).getText().contains("Follow · "));
                var tabs = ui.getTabbedPane();
                assertEquals(
                        "Follow · " + billing.getAbsolutePath(), tabs.getToolTipTextAt(tabs.indexOfComponent(second)));
                assertTrue(menu.getItem(1).isSelected());
                assertFalse(menu.getItem(0).isSelected());
                String label = menu.getItem(2).getText();
                assertEquals(label, tabs.getToolTipTextAt(tabs.getTabCount() - 1));
                assertTrue(label.contains("example.test"));
                assertTrue(label.contains("checks.service"));
                assertFalse(label.contains("private"));
                assertFalse(label.contains("journalctl"));
                menu.getItem(0).doClick(0);
                menu.setPopupMenuVisible(false);
                var first = ui.getCurrentLogPanel();
                assertNotSame(first, second);
                assertEquals("", first.getFindText());
                var next = sources(first);
                next.doClick(0);
                next.getItem(2).doClick(0);
                next.setPopupMenuVisible(false);
                assertSame(ssh, ui.getCurrentLogPanel().getLogSource());
                assertFalse(ssh.isRunning());
                ui.getTabbedPane().remove(first);
                var remaining = sources(ui.getCurrentLogPanel());
                remaining.doClick(0);
                assertEquals(2, remaining.getItemCount());
                remaining.getItem(0).doClick(0);
                remaining.setPopupMenuVisible(false);
                assertSame(second, ui.getCurrentLogPanel());
                assertEquals("MSG ~= 'charged'", second.getFindText());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(r -> r.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", previous);
        }
    }

    private JMenu sources(Container parent) {
        for (var child : parent.getComponents()) {
            if (child instanceof JMenu && "Sources".equals(((JMenu) child).getText())) return (JMenu) child;
            if (child instanceof Container) {
                var nested = sources((Container) child);
                if (nested != null) return nested;
            }
        }
        return null;
    }
}

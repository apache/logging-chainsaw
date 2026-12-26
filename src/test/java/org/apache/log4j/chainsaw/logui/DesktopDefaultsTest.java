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
package org.apache.log4j.chainsaw.logui;

import static org.junit.Assert.*;

import java.awt.*;
import javax.swing.*;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DesktopDefaultsTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void startupDoesNotPrintBeanInspectionDebugTraces() {
        var logger = org.apache.logging.log4j.LogManager.getLogger(
                "org.apache.commons.beanutils.FluentPropertyBeanIntrospector");
        assertFalse(logger.isDebugEnabled());
        assertTrue(logger.isWarnEnabled());
    }

    @Test
    public void restoresNormalBoundsAfterPacking() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var settings = new SettingsManager();
                var config = settings.getGlobalConfiguration();
                config.setProperty("main.window.x", 78);
                config.setProperty("main.window.y", 85);
                config.setProperty("main.window.width", 910);
                config.setProperty("main.window.height", 600);
                var ui = new LogUI(settings);
                try {
                    ui.activateViewer();
                    assertEquals(new Rectangle(78, 85, 910, 600), ui.getBounds());
                    assertEquals(Frame.NORMAL, ui.getExtendedState());
                    ui.setBounds(120, 110, 950, 620);
                    ui.saveWindowSettings();
                    settings.saveGlobalSettings();
                    var restored = new LogUI(new SettingsManager());
                    try {
                        restored.activateViewer();
                        assertEquals(new Rectangle(120, 110, 950, 620), restored.getBounds());
                    } finally {
                        restored.dispose();
                    }
                } finally {
                    ui.dispose();
                }
            });
        } finally {
            System.setProperty("user.home", original);
        }
    }

    @Test
    public void controlsHaveRoomForThePointer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var button = new JButton();
            org.apache.log4j.chainsaw.icons.ToolbarIcon.OPEN.install(button);
            assertTrue(button.getMargin().top >= 6);
            assertTrue(button.getMargin().left >= 8);
        });
    }

    @Test
    public void previewHeadersKeepColumnKeysInBothThemes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var previous = UIManager.getLookAndFeel();
            try {
                for (var theme :
                        new LookAndFeel[] {new com.formdev.flatlaf.FlatLightLaf(), new com.formdev.flatlaf.FlatDarkLaf()
                        }) {
                    UIManager.setLookAndFeel(theme);
                    var table =
                            new JTable(new Object[][] {}, new Object[] {"TIMESTAMP", "MESSAGE", "SERVICE", "traceId"});
                    var renderer = new org.apache.log4j.chainsaw.components.elements.sorttable.SortHeaderRenderer();
                    int column = 0;
                    for (String expected : new String[] {"Time", "Message", "Service", "traceId"}) {
                        var label = (JLabel) renderer.getTableCellRendererComponent(
                                table, table.getColumnName(column), false, false, -1, column++);
                        assertEquals(expected, label.getText());
                        assertEquals(SwingConstants.LEADING, label.getHorizontalAlignment());
                        assertTrue(label.getFont().isBold());
                        assertTrue(label.getPreferredSize().height >= 28);
                        assertEquals(
                                new Color(theme instanceof com.formdev.flatlaf.FlatLightLaf ? 0xF4F6F9 : 0x252D39),
                                label.getBackground());
                    }
                    assertEquals("TIMESTAMP", table.getColumnName(0));
                }
            } catch (UnsupportedLookAndFeelException e) {
                throw new AssertionError(e);
            } finally {
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            }
        });
    }
}

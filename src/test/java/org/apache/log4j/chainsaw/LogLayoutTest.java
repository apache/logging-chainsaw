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
package org.apache.log4j.chainsaw;

import static org.junit.Assert.*;

import java.awt.*;
import javax.swing.*;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LogLayoutTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;

    @Test
    public void tableGetsSpareSpaceAndManualSizesSurviveToggles() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var file = home.newFile("layout.log");
            var settings = new SettingsManager();
            settings.getGlobalConfiguration().setProperty("main.window.width", 1100);
            settings.getGlobalConfiguration().setProperty("main.window.height", 700);
            int[] savedHeight = new int[1];
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(settings);
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                var panel = ui.getCurrentLogPanel();
                assertFalse(panel.isLogTreeVisible());
                panel.toggleLogTreeVisible();
                assertTrue(panel.isLogTreeVisible());
                var sidebar = split(panel);
                var detail = (JSplitPane) sidebar.getRightComponent();
                // Exercise the actual split panes without asynchronous window manager resize events.
                sidebar.setSize(1800, 1100);
                sidebar.validate();
                assertEquals(JSplitPane.HORIZONTAL_SPLIT, detail.getOrientation());
                assertTrue(detail.getRightComponent().getWidth() >= 450);
                sidebar.setSize(1280, 1100);
                sidebar.validate();
                assertEquals(JSplitPane.VERTICAL_SPLIT, detail.getOrientation());
                int height = detail.getBottomComponent().getHeight();
                assertTrue("Details height " + height, height >= 120 && height <= 190);
                int width = sidebar.getLeftComponent().getWidth();
                assertTrue("Sidebar width " + width, width >= 140 && width <= 190);
                sidebar.setSize(1280, 670);
                sidebar.validate();
                assertTrue(
                        "Room for the message line", detail.getBottomComponent().getHeight() >= 150);
                sidebar.setSize(1100, 560);
                sidebar.validate();
                assertTrue(detail.getBottomComponent().getHeight() >= 100);
                assertTrue(detail.getTopComponent().getHeight() >= detail.getHeight() * 0.65);
                sidebar.setDividerLocation(211);
                detail.setDividerLocation(350);
                sidebar.validate();
                panel.toggleDetailVisible();
                panel.toggleLogTreeVisible();
                sidebar.validate();
                panel.toggleDetailVisible();
                panel.toggleLogTreeVisible();
                sidebar.validate();
                assertEquals(211, sidebar.getDividerLocation());
                assertEquals(350, detail.getDividerLocation());
                savedHeight[0] = detail.getBottomComponent().getHeight();
                panel.saveSettings();
                settings.saveAllSettings();
                ui.getSources().forEach(r -> r.shutdown());
                ui.dispose();
            });
            SwingUtilities.invokeAndWait(() -> {
                var restored = new SettingsManager();
                assertEquals(
                        savedHeight[0], restored.getTabSettings(file.getName()).getInt("logpanel.detailHeight"));
                ui = new LogUI(restored);
                ui.activateViewer();
                ui.openLogFile(file, false);
            });
            SwingUtilities.invokeAndWait(() -> {
                var sidebar = split(ui.getCurrentLogPanel());
                var detail = (JSplitPane) sidebar.getRightComponent();
                // Start from a known orientation regardless of the initial desktop size.
                sidebar.setSize(1920, 900);
                sidebar.validate();
                assertEquals(JSplitPane.HORIZONTAL_SPLIT, detail.getOrientation());
                sidebar.setSize(1500, 900);
                sidebar.validate();
                assertEquals(211, sidebar.getDividerLocation());
                assertEquals(JSplitPane.VERTICAL_SPLIT, detail.getOrientation());
                assertEquals(savedHeight[0], detail.getBottomComponent().getHeight());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(r -> r.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", original);
        }
    }

    private static JSplitPane split(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JSplitPane) return (JSplitPane) child;
            if (child instanceof Container) {
                JSplitPane result = split((Container) child);
                if (result != null) return result;
            }
        }
        return null;
    }
}

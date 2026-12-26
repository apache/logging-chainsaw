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

import javax.swing.*;
import org.junit.Test;

public class LogSplitPaneTest {
    @Test
    public void adaptsToUsableWidthAndKeepsTheSameTrace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var trace = new JTextArea("selected trace");
            trace.select(0, 8);
            var pane = new LogSplitPane(JSplitPane.VERTICAL_SPLIT, new JPanel(), trace, -1, -1);
            size(pane, 1200);
            assertEquals(JSplitPane.VERTICAL_SPLIT, pane.getOrientation());
            size(pane, 1800);
            assertEquals(JSplitPane.HORIZONTAL_SPLIT, pane.getOrientation());
            assertTrue(trace.getWidth() >= 500);
            assertEquals("selected", trace.getSelectedText());
            size(pane, 1200);
            assertEquals(JSplitPane.VERTICAL_SPLIT, pane.getOrientation());
            assertEquals(-1, pane.manualSize());
        });
    }

    private static void size(LogSplitPane pane, int width) {
        pane.setSize(width, 800);
        pane.doLayout();
    }

    @Test
    public void manualChoiceSurvivesResizeAndKeepsSeparateDividerSizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var pane = new LogSplitPane(JSplitPane.VERTICAL_SPLIT, new JPanel(), new JPanel(), 200, -1);
            pane.setPlacement(LogSplitPane.Placement.RIGHT);
            size(pane, 1200);
            assertEquals(JSplitPane.HORIZONTAL_SPLIT, pane.getOrientation());
            pane.setDividerLocation(1200 - pane.getDividerSize() - 480);
            pane.doLayout();
            assertEquals(480, pane.rightWidth());
            pane.setPlacement(LogSplitPane.Placement.BELOW);
            size(pane, 1900);
            assertEquals(JSplitPane.VERTICAL_SPLIT, pane.getOrientation());
            assertEquals(200, pane.manualSize());
            pane.setPlacement(LogSplitPane.Placement.AUTO);
            size(pane, 1900);
            assertEquals(1900 - pane.getDividerSize() - 480, pane.getDividerLocation());
            var sidebar = new LogSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JPanel(), pane, 160, -1);
            size(sidebar, 1900);
            assertEquals(160, sidebar.getDividerLocation());
        });
    }

    @Test
    public void remembersPlacementPerTabAndDefaultsToAuto() {
        var config = new org.apache.log4j.chainsaw.prefs.Settings();
        var prefs = new LogPanelPreferenceModel(config);
        assertEquals(LogSplitPane.Placement.AUTO, prefs.detailPlacement());
        assertEquals("HH:mm:ss.SSS", prefs.getDateFormatPattern());
        prefs.saveDetailPlacement(LogSplitPane.Placement.RIGHT, 510);
        var reopened = new LogPanelPreferenceModel(config);
        assertEquals(LogSplitPane.Placement.RIGHT, reopened.detailPlacement());
        assertEquals(510, reopened.detailWidth());
        assertEquals(-1, reopened.detailHeight());
    }

    @Test
    public void traceActionsFitANarrowInspector() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var bar = new TraceNavigation(new JEditorPane()).controls;
            bar.setSize(360, 100);
            bar.setSize(360, bar.getPreferredSize().height);
            bar.doLayout();
            for (var c : bar.getComponents()) {
                if (!c.isVisible()) continue;
                assertTrue(c.getX() >= 0 && c.getX() + c.getWidth() <= 360);
                assertTrue(c.getY() + c.getHeight() <= bar.getHeight());
                if (c instanceof JTextField) assertTrue(c.getWidth() >= 80);
            }
        });
    }

    @Test
    public void headerReservesBothToolbarRowsOnFirstResize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var header = new JPanel(new java.awt.BorderLayout());
            var bar = new JToolBar();
            bar.setLayout(new DetailToolbarLayout());
            for (int i = 0; i < 6; i++) bar.add(new JButton("Stack trace"));
            header.add(bar, java.awt.BorderLayout.NORTH);
            var cause = new JLabel("Root cause");
            header.add(cause, java.awt.BorderLayout.SOUTH);
            bar.setSize(1500, 32);
            header.setSize(350, 100);
            header.setSize(350, header.getPreferredSize().height);
            header.doLayout();
            assertTrue(bar.getY() + bar.getHeight() <= cause.getY());
        });
    }

    @Test
    public void leavesRoomForTheTraceUnderWrappedControls() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var pane = new LogSplitPane(JSplitPane.VERTICAL_SPLIT, new JPanel(), new JPanel(), -1, -1);
            pane.setSize(448, 328);
            pane.doLayout();
            assertTrue(pane.getBottomComponent().getHeight() >= 150);
            assertTrue(pane.getTopComponent().getHeight() >= 150);
        });
    }
}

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

import com.formdev.flatlaf.FlatDarkLaf;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import javax.swing.*;
import org.apache.log4j.chainsaw.color.RuleColorizer;
import org.apache.log4j.chainsaw.components.elements.sorttable.JSortTable;
import org.apache.log4j.chainsaw.components.logpanel.LogPanelPreferenceModel;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ThemePreferenceTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void restoresBothThemesAfterSavingAndDiscardsCancelledChanges() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String previous = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var panel = preferences();
                String current = UIManager.getLookAndFeel().getClass().getName();
                var initial = find(panel, JRadioButton.class, current);
                assertNotNull(initial);
                assertTrue(initial.isSelected());
                for (String name : new String[] {"Light", "Dark"}) {
                    String className = "com.formdev.flatlaf.Flat" + name + "Laf";
                    var button = find(panel, JRadioButton.class, "FlatLaf " + name);
                    assertNotNull("Missing FlatLaf " + name, button);
                    button.doClick();
                    panel.getOkButton().doClick();
                    assertEquals(
                            className,
                            new SettingsManager().getGlobalConfiguration().getString("lookAndFeelClassName"));
                    panel = preferences();
                    assertTrue(
                            find(panel, JRadioButton.class, "FlatLaf " + name).isSelected());
                }
                find(panel, JRadioButton.class, "FlatLaf Light").doClick();
                panel.getCancelButton().doClick();
                assertTrue(find(panel, JRadioButton.class, "FlatLaf Dark").isSelected());
                find(panel, JRadioButton.class, current).doClick();
                panel.getOkButton().doClick();
                assertTrue(find(preferences(), JRadioButton.class, current).isSelected());
            });
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    @Test
    public void darkModeUsesThemeColorsForEventsHeadersAndSelection() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        String previous = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        var original = UIManager.getLookAndFeel();
        try {
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(FlatDarkLaf.setup());
                var settings = new SettingsManager();
                var config = settings.getGlobalConfiguration();
                var colors = new RuleColorizer();
                for (var rule : colors.getRules()) {
                    assertTrue(
                            "Dark severity background",
                            rule.getBackgroundColor().getRed() < 128);
                    assertTrue("Light severity text", rule.getForegroundColor().getRed() > 200);
                }
                var model = new ChainsawCyclicBufferTableModel(5, colors, "theme");
                var table = new JSortTable(model);
                var renderer = new TableColorizingRenderer(
                        settings,
                        colors,
                        model,
                        new LogPanelPreferenceModel(config),
                        new ApplicationPreferenceModel(config),
                        true);
                for (int i = 0; i < 2; i++) {
                    model.isAddRow(new LoggingEventWrapper(new ChainsawLoggingEventBuilder()
                            .setLogger("test")
                            .setLevel(Level.INFO)
                            .setTimestamp(Instant.now())
                            .setMessage("hello")
                            .create()));
                    var cell = renderer.getTableCellRendererComponent(
                            table, "hello", false, false, i, ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1);
                    assertTrue("Dark row " + i, cell.getBackground().getRed() < 128);
                    assertEquals(table.getForeground(), cell.getForeground());
                }
                var selected = renderer.getTableCellRendererComponent(
                        table, "hello", true, false, 0, ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1);
                assertEquals(table.getSelectionBackground(), selected.getBackground());
                assertEquals(
                        UIManager.getColor("TableHeader.background"),
                        table.getTableHeader().getBackground());
            });
        } finally {
            System.setProperty("user.home", previous);
            SwingUtilities.invokeAndWait(() -> {
                try {
                    UIManager.setLookAndFeel(original);
                } catch (UnsupportedLookAndFeelException ex) {
                    throw new AssertionError(ex);
                }
            });
        }
    }

    private ApplicationPreferenceModelPanel preferences() {
        var settings = new SettingsManager();
        var panel = new ApplicationPreferenceModelPanel(
                settings, new ApplicationPreferenceModel(settings.getGlobalConfiguration()));
        find(panel, JTree.class, null).setSelectionRow(1);
        return panel;
    }

    private static <T> T find(Container parent, Class<T> type, String label) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)
                    && (label == null
                            || label.equals(((AbstractButton) child).getText().trim())
                            || label.equals(((AbstractButton) child).getActionCommand()))) return type.cast(child);
            if (child instanceof Container) {
                T result = find((Container) child, type, label);
                if (result != null) return result;
            }
        }
        return null;
    }
}

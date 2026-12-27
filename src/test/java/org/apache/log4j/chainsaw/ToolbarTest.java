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
import java.awt.image.BufferedImage;
import java.util.HashSet;
import javax.swing.*;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ToolbarTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void toolbarHasNamedScalableIconsAndKeepsActions() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        String original = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var ui = new LogUI(new SettingsManager());
                try {
                    ui.activateViewer();
                    var sizes = ui.getIconImages().stream()
                            .map(image -> image.getWidth(null))
                            .toList();
                    assertTrue(sizes.toString(), sizes.containsAll(java.util.List.of(16, 32, 128, 512)));
                    var content = ui.getContentPane();
                    var toolbar =
                            (JToolBar) ((BorderLayout) content.getLayout()).getLayoutComponent(BorderLayout.NORTH);
                    var names = new HashSet<String>();
                    var icons = new HashSet<Icon>();
                    for (var child : toolbar.getComponents()) {
                        if (!(child instanceof AbstractButton)) continue;
                        var button = (AbstractButton) child;
                        var icon = button.getIcon();
                        assertNotNull(button.getAction());
                        assertNotNull(button.getToolTipText());
                        assertTrue(icon.getIconWidth() >= 18);
                        assertEquals(icon.getIconWidth(), icon.getIconHeight());
                        String name = button.getAccessibleContext().getAccessibleName();
                        assertNotNull(name);
                        assertFalse(name.isBlank());
                        assertTrue(names.add(name));
                        assertTrue(icons.add(icon));
                        var sample = new JButton();
                        sample.setForeground(Color.BLACK);
                        var light = paint(sample, icon);
                        sample.setForeground(Color.WHITE);
                        var dark = paint(sample, icon);
                        assertFalse(java.util.Arrays.equals(light, dark));
                        sample.setEnabled(false);
                        assertFalse(java.util.Arrays.equals(dark, paint(sample, button.getDisabledIcon())));
                    }
                    toolbar.getPreferredSize();
                    toolbar.setSize(1280, 40);
                    toolbar.doLayout();
                    var open = (AbstractButton) toolbar.getComponent(0);
                    assertEquals("Open ▾", open.getText());
                    assertTrue(open.getWidth() >= open.getPreferredSize().width);
                    var pause = java.util.Arrays.stream(toolbar.getComponents())
                            .filter(c -> c instanceof AbstractButton b && "Pause".equals(b.getText()))
                            .map(AbstractButton.class::cast)
                            .findFirst()
                            .orElseThrow();
                    pause.setSelected(true);
                    assertEquals("Resume", pause.getText());
                    toolbar.setSize(640, 40);
                    toolbar.doLayout();
                    assertTrue(open.getText() == null || open.getText().isEmpty());
                    toolbar.getPreferredSize();
                    toolbar.setSize(1280, 40);
                    toolbar.doLayout();
                    assertEquals("Resume", pause.getText());
                    var stopKey = KeyStroke.getKeyStroke(
                            java.awt.event.KeyEvent.VK_PERIOD,
                            Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
                    boolean stop = false;
                    boolean bookmarks = false;
                    boolean docker = false;
                    for (int i = 0; i < ui.getJMenuBar().getMenuCount(); i++) {
                        JMenu menu = ui.getJMenuBar().getMenu(i);
                        if (menu == null) continue;
                        if ("Bookmarks".equals(menu.getText())) bookmarks = true;
                        for (Component entry : menu.getMenuComponents()) {
                            if ("Bookmarks".equals(menu.getText())
                                    && entry instanceof JMenu
                                    && "Docker".equals(((JMenu) entry).getText())) docker = true;
                            if (entry instanceof JMenuItem item && "Stop Reading".equals(item.getText())) {
                                assertEquals(stopKey, item.getAccelerator());
                                stop = true;
                            }
                            if (entry instanceof JMenuItem)
                                assertFalse(String.valueOf(((JMenuItem) entry).getText())
                                        .contains("Receiver"));
                        }
                    }
                    assertTrue(stop);
                    assertTrue(bookmarks);
                    assertTrue("Docker bookmarks", docker);
                    assertFalse(names.contains("Receivers"));
                    assertEquals(10, names.size());
                } finally {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
        } finally {
            System.setProperty("user.home", original);
        }
    }

    private static int[] paint(AbstractButton button, Icon icon) {
        int size = 2 * icon.getIconWidth();
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            g.scale(2, 2);
            icon.paintIcon(button, g, 0, 0);
        } finally {
            g.dispose();
        }
        return image.getRGB(0, 0, size, size, null, 0, size);
    }
}

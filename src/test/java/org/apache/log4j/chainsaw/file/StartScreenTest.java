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

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.*;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.apache.log4j.rule.ColorRule;
import org.apache.log4j.rule.ExpressionRule;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class StartScreenTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private String previous;
    private LogUI ui;

    @Before
    public void start() throws Exception {
        previous = System.getProperty("user.home");
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        new BookmarkLibrary(SettingsManager.getSettingsDirectory().toPath())
                .addFile("Saved checkout", home.newFile("checkout.log").toPath(), false);
        SwingUtilities.invokeAndWait(() -> {
            ui = new LogUI(new SettingsManager());
            ui.activateViewer();
        });
    }

    @After
    public void close() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            if (ui != null) {
                ui.getSources().forEach(source -> source.shutdown());
                ui.dispose();
            }
        });
        System.setProperty("user.home", previous);
    }

    private JMenuItem shortcut(int key) {
        var stroke = KeyStroke.getKeyStroke(key, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        var menu = ui.getJMenuBar();
        for (int i = 0; i < menu.getMenuCount(); i++) {
            for (var item : menu.getMenu(i).getMenuComponents()) {
                if (item instanceof JMenuItem action && stroke.equals(action.getAccelerator())) return action;
            }
        }
        throw new AssertionError(stroke);
    }

    @Test
    public void newWindowKeepsItsOwnReader() throws Exception {
        var file = home.newFile("follow.log");
        var other = new LogUI[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                ui.openLogFile(file, true);
                var action = shortcut(java.awt.event.KeyEvent.VK_N);
                assertEquals("New Window", action.getText());
                action.doClick(0);
                other[0] = java.util.Arrays.stream(java.awt.Window.getWindows())
                        .filter(w -> w instanceof LogUI && w != ui && w.isShowing())
                        .map(LogUI.class::cast)
                        .findFirst()
                        .orElseThrow();
                assertSame(ui.recentFiles(), other[0].recentFiles());
                assertTrue(other[0].getSources().isEmpty());
                other[0].openLogFile(file, true);
            });
            SwingUtilities.invokeAndWait(() -> {
                var first = ui.getSources().getFirst();
                var second = other[0].getSources().getFirst();
                assertNotSame(first, second);
                assertTrue(first.isRunning());
                ui.dispatchEvent(new java.awt.event.WindowEvent(ui, java.awt.event.WindowEvent.WINDOW_CLOSING));
                assertFalse(first.isRunning());
                assertTrue(second.isRunning());
            });
            java.nio.file.Files.writeString(file.toPath(), "after close\n", java.nio.file.StandardOpenOption.APPEND);
            var received = new java.util.concurrent.atomic.AtomicBoolean();
            for (int attempt = 0; attempt < 100 && !received.get(); attempt++) {
                Thread.sleep(50);
                SwingUtilities.invokeAndWait(() -> received.set(
                        !other[0].getCurrentLogPanel().snapshotEvents().isEmpty()));
            }
            assertTrue(received.get());
            SwingUtilities.invokeAndWait(() -> {
                var second = other[0].getSources().getFirst();
                other[0].closeSelectedTab();
                assertFalse(second.isRunning());
                assertFalse(other[0].isDisplayable());
            });
        } finally {
            if (other[0] != null) SwingUtilities.invokeAndWait(other[0]::dispose);
        }
    }

    @Test
    public void multipleFilesStayTogetherAndQueuedReadersDoNotStealFocus() throws Exception {
        var first = home.newFile("first.log");
        var second = home.newFile("second.log");
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            ui.newTab();
            tabs.setSelectedIndex(0);
            ui.openLogFile(first, false);
            ui.openLogFile(second, false);
            assertEquals("first.log", tabs.getTitleAt(0));
            assertEquals("second.log", tabs.getTitleAt(1));
            assertEquals("New Tab", tabs.getTitleAt(2));
            tabs.setSelectedIndex(2);
        });
        SwingUtilities.invokeAndWait(() -> assertEquals(2, ui.getTabbedPane().getSelectedIndex()));
    }

    @Test
    public void pickerReusesMatchingInputsWithoutMixingModes() throws Exception {
        var file = home.newFile("example.log");
        SwingUtilities.invokeAndWait(() -> {
            try {
                var snapshot = ui.openLogFile(file, false, null);
                ui.newTab();
                assertSame(snapshot, ui.openLogFile(file, false, null));
                ui.newTab();
                assertNotSame(snapshot, ui.openLogFile(file, true, null));
                ui.newTab();
                var docker =
                        ui.openRemoteLog(TextLogSource.docker("worker", new ProcessBuilder("unused"), ignored -> {}));
                ui.newTab();
                assertSame(
                        docker,
                        ui.openRemoteLog(TextLogSource.docker("worker", new ProcessBuilder("unused"), ignored -> {})));
                assertEquals(3, ui.getTabbedPane().getTabCount());
                assertEquals(3, ui.getSources().size());
            } finally {
                for (var panel : ui.sourcePanels()) ui.closeTab(panel);
            }
        });
    }

    @Test
    public void lastPickerClosesTheWindow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            var header = (Container) tabs.getTabComponentAt(0);
            var close = (JButton) find(header, "Close New Tab");
            assertTrue(close.isVisible());
            ui.newTab();
            assertTrue(close.isVisible());
            var selected = tabs.getSelectedComponent();
            close.doClick(0);
            assertSame(selected, tabs.getSelectedComponent());
            assertTrue(shortcut(java.awt.event.KeyEvent.VK_W).isEnabled());
            assertEquals(1, tabs.getTabCount());
            shortcut(java.awt.event.KeyEvent.VK_W).doClick(0);
            assertFalse(ui.isDisplayable());
        });
    }

    @Test
    public void plusAndBackgroundCloseKeepTheOtherPicker() throws Exception {
        var file = home.newFile("first.log");
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            var plus = (JButton) java.util.Arrays.stream(((Container) tabs.getTabComponentAt(0)).getComponents())
                    .filter(c -> c instanceof JButton button
                            && "New Tab".equals(button.getAccessibleContext().getAccessibleName()))
                    .findFirst()
                    .orElseThrow();
            assertNotNull(plus);
            plus.doClick(0);
            var second = tabs.getSelectedComponent();
            assertEquals(2, tabs.getTabCount());
            tabs.setSelectedIndex(0);
            ui.openLogFile(file, false);
            assertEquals("first.log", tabs.getTitleAt(0));
            assertSame(second, tabs.getComponentAt(1));
            tabs.setSelectedComponent(second);
            var header = (Container) tabs.getTabComponentAt(0);
            ((JButton) find(header, "Close first.log")).doClick(0);
            assertSame(second, tabs.getSelectedComponent());
            assertTrue(ui.getSources().isEmpty());
            assertNotNull(find((Container) second, "Recently opened"));
        });
    }

    @Test
    public void duplicateSshFromPickerReusesItsReader() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            ui.streamSsh("demo", "journalctl -u app", null, "Orders");
            var first = ui.getCurrentLogPanel();
            try {
                shortcut(java.awt.event.KeyEvent.VK_T).doClick(0);
                ui.streamSsh("demo", "journalctl -u app", null, "Orders");
                assertEquals(1, tabs.getTabCount());
                assertSame(first, ui.getCurrentLogPanel());
                assertEquals(1, ui.getSources().size());
            } finally {
                ui.closeTab(first);
                for (var panel : ui.sourcePanels()) ui.closeTab(panel);
            }
        });
    }

    @Test
    public void opensAndClosesNewTabsLikeASourcePicker() throws Exception {
        var file = home.newFile("orders.log");
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            assertEquals("New Tab", tabs.getTitleAt(0));
            ui.openLogFile(file, false);
            assertEquals(1, tabs.getTabCount());
            assertEquals("orders.log", tabs.getTitleAt(0));
            var source = tabs.getSelectedComponent();
            var newTab = shortcut(java.awt.event.KeyEvent.VK_T);
            assertEquals("New Tab", newTab.getText());
            newTab.doClick(0);
            assertEquals(2, tabs.getTabCount());
            assertNotNull(find((Container) tabs.getSelectedComponent(), "SSH"));
            var close = shortcut(java.awt.event.KeyEvent.VK_W);
            close.doClick(0);
            assertSame(source, tabs.getSelectedComponent());
            close.doClick(0);
            assertTrue(ui.getSources().isEmpty());
            assertFalse(ui.isDisplayable());
        });
    }

    @Test
    public void opensInternalLogsOnlyFromViewAndReusesTheTab() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            assertEquals(1, tabs.getTabCount());
            var menu = ui.getJMenuBar();
            for (int i = 0; i < menu.getMenuCount(); i++) {
                var view = menu.getMenu(i);
                if (view == null || !"View".equals(view.getText())) continue;
                for (var item : view.getMenuComponents()) {
                    if (item instanceof JMenuItem logs && "Chainsaw logs".equals(logs.getText())) {
                        logs.doClick(0);
                        var internal = tabs.getSelectedComponent();
                        assertEquals("Chainsaw logs", tabs.getTitleAt(tabs.getSelectedIndex()));
                        logs.doClick(0);
                        assertEquals(2, tabs.getTabCount());
                        tabs.remove(internal);
                        logs.doClick(0);
                        assertSame(internal, tabs.getSelectedComponent());
                        return;
                    }
                }
            }
            fail("Missing View menu item for Chainsaw logs");
        });
    }

    @Test
    public void openFileHasVisibleContentOnTheNativeButtonFace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var start = (Container) ui.getTabbedPane().getComponentAt(0);
            var button = (JButton) find(start, "Open file");
            button.setSize(220, 56);
            var image = new java.awt.image.BufferedImage(220, 56, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try {
                button.printAll(graphics);
            } finally {
                graphics.dispose();
            }
            int ink = 0;
            for (int y = 16; y < 40; y++) {
                int background = new Color(image.getRGB(20, y)).getGreen();
                for (int x = 40; x < 180; x++) {
                    if (Math.abs(new Color(image.getRGB(x, y)).getGreen() - background) > 90) ink++;
                }
            }
            assertTrue("Open file icon and label need visible contrast", ink > 80);
        });
    }

    @Test
    public void showsSourcesAndBookmarksWithoutOpeningThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var tabs = ui.getTabbedPane();
            assertEquals("New Tab", tabs.getTitleAt(0));
            var start = (Container) tabs.getComponentAt(0);
            for (String name : new String[] {
                "Open file",
                "Docker",
                "Kubernetes",
                "AWS",
                "SSH",
                "Open snapshot",
                "Saved checkout",
                "Open investigation…"
            }) {
                var button = find(start, name);
                assertNotNull(name, button);
                assertTrue(button.isFocusable());
            }
            assertNotNull(find(start, "Recently opened"));
            assertNotNull(tabs.getDropTarget());
            assertTrue(ui.getSources().isEmpty());
        });
    }

    @Test
    public void recentFilesKeepTheirPathsAndOpeningMode() throws Exception {
        var first = new File(home.newFolder("a,b"), "app.log");
        var second = new File(home.newFolder("b"), "app.log");
        assertTrue(first.createNewFile());
        assertTrue(second.createNewFile());
        SwingUtilities.invokeAndWait(() -> {
            ui.openLogFile(first, false);
            ui.openLogFile(second, true);
            var menu = recent();
            assertEquals(2, menu.getItemCount());
            assertTrue(menu.getItem(0).getText().contains(second.getPath()));
            assertTrue(menu.getItem(1).getText().contains(first.getPath()));
            menu.getItem(1).doClick(0);
            assertEquals(2, menu.getItemCount());
            assertTrue(menu.getItem(0).getText().contains(first.getPath()));
        });
        SwingUtilities.invokeAndWait(
                () -> assertFalse(ui.getCurrentLogPanel().getLogSource().isLive()));
    }

    @Test
    public void historySurvivesRestartAndClearWithoutReopeningAnything() throws Exception {
        var settings = new SettingsManager();
        var history = new org.apache.log4j.chainsaw.prefs.MRUFileList(settings.getGlobalConfiguration());
        for (int i = 0; i < 7; i++) history.opened(new File(home.getRoot(), i + ", ü.log"), i % 2 == 1);
        settings.saveGlobalSettings();
        var restored = new org.apache.log4j.chainsaw.prefs.MRUFileList(new SettingsManager().getGlobalConfiguration());
        assertEquals(5, restored.entries().size());
        assertEquals(history.entries(), restored.entries());
        assertFalse(restored.entries().getFirst().follow());
        restored.clear();
        assertTrue(restored.entries().isEmpty());
    }

    @Test
    public void historyRejectsRemoteRelativeAndAmbiguousEntries() {
        var config = new SettingsManager().getGlobalConfiguration();
        config.setProperty("recent.file.0", "file://host/app.log");
        config.setProperty("recent.file.1", "ssh://example/app.log");
        config.setProperty("recent.file.2", "file:relative.log");
        config.setProperty("recent.file.3", "file:///tmp/../other.log");
        assertTrue(new org.apache.log4j.chainsaw.prefs.MRUFileList(config)
                .entries()
                .isEmpty());
    }

    private JMenu recent() {
        for (var item : ui.getJMenuBar().getMenu(0).getMenuComponents()) {
            if (item instanceof JMenu menu && "Recently opened".equals(menu.getText())) return menu;
        }
        throw new AssertionError("Missing Recently opened menu");
    }

    private static JComponent find(Container box, String text) {
        for (var child : box.getComponents()) {
            if (child instanceof AbstractButton button
                    && text.equals(button.getAccessibleContext().getAccessibleName())) return button;
            if (child instanceof JLabel label && text.equals(label.getText())) return label;
            if (child instanceof Container nested) {
                var result = find(nested, text);
                if (result != null) return result;
            }
        }
        return null;
    }

    @Test
    public void reviewStartsNothingUntilIChooseTheLocalFile() throws Exception {
        var root = SettingsManager.getSettingsDirectory().toPath();
        new JournalBookmark("Orders", "staging", "api.service", "", false).save(root.resolve("journals"));
        var file = new File(home.getRoot(), "checkout.log");
        SwingUtilities.invokeAndWait(() -> ui.openLogFile(file, false));
        SwingUtilities.invokeAndWait(() -> {
            var panel = ui.getCurrentLogPanel();
            panel.setRefineFocusText("LEVEL >= WARN");
            panel.setFindText("MSG ~= 'timeout'");
            panel.setDetailsPosition("RIGHT");
            panel.getCurrentRuleColorizer().setRules(List.of());
            var views = new ArrayList<>(InvestigationPanel.capture(ui));
            assertEquals(1, views.size());
            views.add(new Investigation.View(
                    Investigation.Kind.SSH, "Orders", true, "", "", false, true, "AUTO", "", "", List.of(), Map.of()));
            ui.closeTab(panel);
            var menu = new JournalBookmarksMenu(ui);
            var review = new InvestigationPanel(ui, menu, views);
            assertTrue(ui.getSources().isEmpty());
            var local = review.choices.getFirst().getAccessibleContext();
            assertTrue(local.getAccessibleName().contains("checkout.log"));
            assertNotNull(local.getAccessibleDescription());
            assertTrue(local.getAccessibleDescription().contains("LEVEL >= WARN"));
            assertTrue(local.getAccessibleDescription().contains("timeout"));
            var remote = review.choices.get(1).getAccessibleContext();
            assertTrue(remote.getAccessibleName().contains("Orders"));
            assertTrue(remote.getAccessibleDescription().contains("will connect"));
            assertTrue(review.open
                    .getAccessibleContext()
                    .getAccessibleDescription()
                    .contains("will connect"));
            assertFalse(review.open.isEnabled());
            review.choices.get(1).doClick(0);
            assertTrue(review.open.isEnabled());
            review.cancel.doClick(0);
            assertTrue(ui.getSources().isEmpty());
            review = new InvestigationPanel(ui, menu, views);
            review.choices.getFirst().doClick(0);
            review.open.doClick(0);
            assertEquals(1, ui.getSources().size());
            assertFalse(ui.getSources().getFirst().isLive());
        });
        SwingUtilities.invokeAndWait(() -> {
            var panel = ui.getCurrentLogPanel();
            assertEquals("LEVEL >= WARN", panel.getRefineFocusText());
            assertEquals("MSG ~= 'timeout'", panel.getFindText());
            assertEquals("RIGHT", panel.detailsPosition());
            assertTrue(panel.getCurrentRuleColorizer().getRules().isEmpty());
        });
    }

    @Test
    public void fileMenuOffersNamedInvestigations() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var menu = ui.getJMenuBar().getMenu(0).getPopupMenu();
            assertNotNull(find(menu, "Save investigation…"));
            assertNotNull(find(menu, "Open Kubernetes logs…"));
            assertNotNull(find(menu, "Follow AWS CloudWatch log stream…"));
            assertNotNull(find(menu, "Open investigation…"));
        });
    }

    @Test
    public void preservesColumnChoicesAndCustomHighlightsAcrossRestart() throws Exception {
        var root = SettingsManager.getSettingsDirectory().toPath();
        var file = new File(home.getRoot(), "checkout.log");
        var store = new Investigation(root);
        var source = TextLogSource.ssh("example", "echo secret", ignored -> {});
        var temp = TextLogSource.ssh("other", "echo other", ignored -> {});
        SwingUtilities.invokeAndWait(() -> {
            var panel = ui.openLogFile(
                    file,
                    true,
                    JavaLayout.compile(JavaLayout.Dialect.LOGBACK, "%d{yyyy-MM-dd HH:mm:ss.SSS} %p %c - %m%n"));
            panel.setColumnModes(Map.of("LOGGER", "Hide"));
            panel.getCurrentRuleColorizer()
                    .setRules(List.of(new ColorRule(
                            "LEVEL >= ERROR", ExpressionRule.getRule("LEVEL >= ERROR"), Color.BLUE, Color.WHITE)));
            source.setBookmarkName("Example");
            ui.addSource(source);
            ui.addSource(temp);
            var views = InvestigationPanel.capture(ui);
            assertEquals(2, views.size());
            assertEquals("Example", views.getLast().target());
            try {
                store.save("Example", views);
            } catch (IOException ex) {
                throw new AssertionError(ex);
            }
            ui.sourcePanels().forEach(ui::closeTab);
            ui.dispose();
            ui = new LogUI(new SettingsManager());
            ui.activateViewer();
        });
        var views = store.load("Example");
        assertFalse(Files.readString(root.resolve("investigations/Example.properties"))
                .contains("secret"));
        SwingUtilities.invokeAndWait(() -> {
            var review = new InvestigationPanel(ui, new JournalBookmarksMenu(ui), views);
            assertTrue(ui.getSources().isEmpty());
            assertFalse(review.choices.getLast().isEnabled());
            review.choices.getFirst().doClick(0);
            review.open.doClick(0);
            var restored = InvestigationPanel.capture(ui);
            assertEquals(views.getFirst(), restored.getFirst());
            assertEquals("Hide", restored.getFirst().columns().get("LOGGER"));
            assertEquals(
                    Color.BLUE.getRGB(),
                    restored.getFirst().highlights().getFirst().background());
        });
    }

    @Test
    public void startOpensAnOfflineDialogThatCanBeCancelled() throws Exception {
        var root = SettingsManager.getSettingsDirectory().toPath();
        new JournalBookmark("Orders", "staging", "api.service", "", false).save(root.resolve("journals"));
        var alias = new Investigation.View(
                Investigation.Kind.SSH, "Orders", true, "", "", true, true, "AUTO", "", "", List.of(), Map.of());
        new Investigation(root).save("Checkout", List.of(alias));
        SwingUtilities.invokeAndWait(() -> {
            boolean[] inspected = {false};
            SwingUtilities.invokeLater(() -> {
                for (var window : ui.getOwnedWindows()) {
                    if (!(window instanceof JDialog dialog) || !dialog.isShowing()) continue;
                    try {
                        var cancel = (JButton) find(dialog, "Cancel");
                        var open = (JButton) find(dialog, "Open selected sources");
                        if (cancel != null && open != null && !open.isEnabled()) {
                            cancel.doClick(0);
                            inspected[0] = !dialog.isShowing();
                        }
                    } finally {
                        dialog.dispose();
                    }
                }
            });
            var start = (Container) ui.getTabbedPane().getComponentAt(0);
            ((JButton) find(start, "Open investigation…")).doClick(0);
            assertTrue(inspected[0]);
            assertTrue(ui.getSources().isEmpty());
        });
    }

    @Test
    public void openingBookmarkAssociatesTheExistingReader() throws Exception {
        var host = new RemoteHost("dummy.invalid", null);
        var bookmark = new JournalBookmark("Orders", host.host(), "orders.service", "", false);
        var other = new JournalBookmark("Second", host.host(), "orders.service", "", false);
        SwingUtilities.invokeAndWait(() -> {
            var menu = new JournalBookmarksMenu(ui);
            var temporary = TextLogSource.remote(
                    "temporary", RemoteHost.journal(false, "orders.service"), host::command, true, ui::streamStatus);
            var panel = ui.addSource(temporary);
            try {
                assertTrue(InvestigationPanel.capture(ui).isEmpty());
                assertSame(panel, menu.connect(bookmark));
                assertEquals("Orders", temporary.bookmarkName());
                assertEquals("Orders", InvestigationPanel.capture(ui).getFirst().target());
                assertSame(panel, menu.connect(other));
                assertEquals("Second", InvestigationPanel.capture(ui).getFirst().target());
                ui.openRemoteLog(
                        TextLogSource.remote("temporary", bookmark.command(), host::command, true, ui::streamStatus));
                assertEquals("Second", InvestigationPanel.capture(ui).getFirst().target());
                assertEquals(1, ui.getSources().size());
            } finally {
                ui.sourcePanels().forEach(ui::closeTab);
            }
        });
    }

    @Test
    public void awsInvestigationKeepsTheBookmarkOffline() throws Exception {
        var target = new CloudWatchLogs.Target("eu-west-1", "/shop/api", "api-1");
        new BookmarkLibrary(SettingsManager.getSettingsDirectory().toPath()).addCloudWatch("Shop API", target);
        SwingUtilities.invokeAndWait(() -> {
            var menu = new JournalBookmarksMenu(ui);
            var source = new CloudWatchLogs(() -> new ProcessBuilder("aws")).stream(target, ui::streamStatus);
            source.setBookmarkName("Shop API");
            var panel = ui.addSource(source);
            try {
                var views = InvestigationPanel.capture(ui);
                assertEquals("AWS", views.getFirst().kind().name());
                assertEquals("Shop API", views.getFirst().target());
                var preview = new InvestigationPanel(ui, menu, views);
                assertTrue(preview.choices.getFirst().isEnabled());
                assertTrue(menu.saved().stream().anyMatch(e -> e.cloudWatch != null && e.available()));
                assertFalse(source.isRunning());
            } finally {
                ui.closeTab(panel);
            }
        });
    }

    @Test
    public void kubernetesInvestigationKeepsTheBookmarkOffline() throws Exception {
        var target = new Kubernetes.Target("qa", "shop", "cart-1", "web");
        new BookmarkLibrary(SettingsManager.getSettingsDirectory().toPath()).addKubernetes("Checkout pod", target);
        SwingUtilities.invokeAndWait(() -> {
            var menu = new JournalBookmarksMenu(ui);
            var source = new Kubernetes(() -> new ProcessBuilder("kubectl")).stream(target, ui::streamStatus);
            var panel = ui.addSource(source);
            try {
                menu.open(menu.saved().stream()
                        .filter(e -> e.kubernetes != null)
                        .findFirst()
                        .orElseThrow());
                assertEquals(1, ui.getSources().size());
                var views = InvestigationPanel.capture(ui);
                assertEquals("KUBERNETES", views.getFirst().kind().name());
                assertEquals("Checkout pod", views.getFirst().target());
                var preview = new InvestigationPanel(ui, menu, views);
                assertTrue(preview.choices.getFirst().isEnabled());
                assertFalse(preview.choices.getFirst().isSelected());
                assertFalse(source.isRunning());
            } finally {
                ui.closeTab(panel);
            }
        });
    }
}

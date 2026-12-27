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

import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.swing.*;
import org.apache.log4j.chainsaw.ChainsawAppender;
import org.apache.log4j.chainsaw.osx.OSXIntegration;
import org.apache.log4j.chainsaw.prefs.MRUFileList;
import org.apache.log4j.chainsaw.prefs.SettingsManager;

/** Owns the application's windows and shared preferences on the Swing event thread. */
public final class ChainsawWindows {
    private final List<LogUI> windows = new ArrayList<>();
    private final SettingsManager settings;
    final MRUFileList recent;
    private final boolean keepOpen;
    private final BooleanSupplier confirm;
    private final Runnable exit;
    private ChainsawAppender appender;

    public static ChainsawWindows application(SettingsManager settings, ChainsawAppender appender) {
        boolean mac = OSXIntegration.IS_OSX;
        var app = new ChainsawWindows(
                settings,
                mac,
                () -> !settings.getGlobalConfiguration().getBoolean("confirmExit", true)
                        || JOptionPane.showConfirmDialog(
                                        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                                                .getActiveWindow(),
                                        "Exit Chainsaw and close all windows?",
                                        "Confirm Exit",
                                        JOptionPane.YES_NO_OPTION)
                                == JOptionPane.YES_OPTION,
                () -> {
                    if (!mac) System.exit(0);
                });
        app.appender = appender;
        if (mac) OSXIntegration.init(app);
        return app;
    }

    ChainsawWindows(SettingsManager settings, boolean keepOpen, BooleanSupplier confirm, Runnable exit) {
        this.settings = settings;
        this.keepOpen = keepOpen;
        this.confirm = confirm;
        this.exit = exit;
        recent = new MRUFileList(settings.getGlobalConfiguration());
    }

    public LogUI newWindow() {
        var window = new LogUI(windows.isEmpty() ? settings : settings.forWindow(), this);
        window.activateViewer();
        return window;
    }

    public JMenuItem newWindowItem() {
        var item = new JMenuItem("New Window");
        item.setAccelerator(KeyStroke.getKeyStroke(
                KeyEvent.VK_N, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        item.addActionListener(e -> newWindow());
        return item;
    }

    public JMenuBar defaultMenu() {
        var menu = new JMenuBar();
        menu.add(new JMenu("File")).add(newWindowItem());
        return menu;
    }

    LogUI active() {
        return windows.isEmpty() ? null : windows.getLast();
    }

    void activate(LogUI window) {
        windows.remove(window);
        windows.add(window);
    }

    void remove(LogUI window) {
        windows.remove(window);
    }

    public LogUI reopen() {
        var window = active();
        if (window == null) return newWindow();
        window.setExtendedState(window.getExtendedState() & ~Frame.ICONIFIED);
        window.toFront();
        return window;
    }

    void close(LogUI window) {
        if (!keepOpen && windows.size() == 1) quit();
        else window.dispose();
    }

    public boolean quit() {
        if (!confirm.getAsBoolean()) return false;
        for (var window : List.copyOf(windows)) {
            window.notifyShutdown();
            window.dispose();
        }
        exit.run();
        return true;
    }

    void updateDiagnostics() {
        if (appender == null) return;
        if (windows.stream().noneMatch(w -> w.diagnostics != null)) {
            appender.setBatchListener(null);
        } else {
            appender.setBatchListener(batch -> {
                for (var window : windows) {
                    if (window.diagnostics != null) window.diagnostics.receiveChainsawEventBatch(batch);
                }
            });
        }
    }
}

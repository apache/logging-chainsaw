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

import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logui.LogUI;

/** Runs in the packaged JVM. The launcher test supplies an empty home and no application classes. */
public final class PortableLauncherProbe {
    private LogUI window;

    private PortableLauncherProbe() {}

    public static void premain(String arguments) throws IOException {
        var home = Path.of(System.getProperty("user.home"));
        var out = new PrintStream(Files.newOutputStream(home.resolve("probe.log")), true);
        System.setOut(out);
        System.setErr(out);
        Files.writeString(
                home.resolve("java.pid"), Long.toString(ProcessHandle.current().pid()));
        new Thread(
                        () -> {
                            try {
                                new PortableLauncherProbe().exercise(home);
                            } catch (Throwable failure) {
                                failure.printStackTrace(out);
                                System.exit(1);
                            }
                        },
                        "Portable launcher check")
                .start();
    }

    private void exercise(Path home) throws Exception {
        await("visible window", () -> {
            for (var frame : Frame.getFrames()) {
                if (frame instanceof LogUI app && app.isShowing()) {
                    window = app;
                    return true;
                }
            }
            return false;
        });
        var file = home.resolve("Example log.log");
        Files.writeString(file, "INFO shop.App - ready\r\n");
        onSwing(() -> window.openLogFile(file.toFile(), true));
        await(
                "initial row",
                () -> window.getCurrentLogPanel() != null
                        && window.getCurrentLogPanel().getFilteredEvents().size() == 1);
        Files.writeString(
                file,
                "ERROR shop.App - failed\r\njava.lang.IllegalStateException: offline\r\n"
                        + "\tat shop.App.run(App.java:7)\r\nINFO shop.App - recovered\r\n",
                StandardOpenOption.APPEND);
        await(
                "three events after append",
                () -> window.getCurrentLogPanel().getFilteredEvents().size() == 3);
        onSwing(() -> window.getCurrentLogPanel().setRefineFocusText("LEVEL >= ERROR"));
        await("one exception with its stack frame", this::filtered);
        shortcut(KeyEvent.VK_T);
        await("new tab", () -> window.getTabbedPane().getTabCount() == 2);
        shortcut(KeyEvent.VK_W);
        await("filter preserved", () -> window.getTabbedPane().getTabCount() == 1 && filtered());
        shortcut(KeyEvent.VK_T);
        onSwing(() -> window.getTabbedPane().setSelectedIndex(0));
        shortcut(KeyEvent.VK_W);
        await(
                "source closed",
                () -> window.sourcePanels().isEmpty() && window.getTabbedPane().getTabCount() == 1);
        onSwing(() -> {
            window.addShutdownListener(() -> System.out.println("PASS shutdown"));
            window.exit();
        });
    }

    private boolean filtered() {
        var rows = window.getCurrentLogPanel().getFilteredEvents();
        return rows.size() == 1
                && rows.getFirst().getLoggingEvent().getMessageBody().contains("App.java:7");
    }

    private void shortcut(int key) throws Exception {
        onSwing(() -> {
            var focus = window.getFocusOwner();
            var event = new KeyEvent(
                    focus == null ? window.getRootPane() : focus,
                    KeyEvent.KEY_PRESSED,
                    System.currentTimeMillis(),
                    Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx(),
                    key,
                    KeyEvent.CHAR_UNDEFINED);
            if (!SwingUtilities.processKeyBindings(event)) throw new AssertionError(event);
        });
    }

    private static void onSwing(Runnable action) throws Exception {
        SwingUtilities.invokeAndWait(action);
    }

    private static void await(String step, Callable<Boolean> condition) throws Exception {
        for (int attempt = 0; attempt < 150; attempt++) {
            var check = new FutureTask<>(condition);
            onSwing(check);
            if (check.get(1, TimeUnit.SECONDS)) {
                System.out.println("PASS " + step);
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Timed out waiting for " + step);
    }
}

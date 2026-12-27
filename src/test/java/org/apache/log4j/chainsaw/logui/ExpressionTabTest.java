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

import static java.nio.file.StandardOpenOption.APPEND;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;

import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ExpressionTabTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private LogUI ui;
    private LogPanel expression;

    @Test
    public void showsHistoryAndFollowsIndependentSourcesOnce() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            Path first = home.newFile("first.log").toPath();
            Path second = home.newFile("second.log").toPath();
            Files.writeString(first, line("INFO", "start") + line("WARN", "slow") + line("ERROR", "failed"));
            Files.writeString(second, line("WARN", "remote"));
            SwingUtilities.invokeAndWait(() -> {
                ui = new LogUI(new SettingsManager());
                ui.activateViewer();
                ui.openLogFile(first.toFile(), true);
            });
            expect(null, "start", "slow", "failed");
            SwingUtilities.invokeAndWait(() -> {
                List<java.awt.Window> existing = List.of(java.awt.Window.getWindows());
                ui.createCustomExpressionLogPanel("LEVEL >= WARN");
                for (java.awt.Window window : java.awt.Window.getWindows()) {
                    if (!existing.contains(window) && window instanceof javax.swing.JDialog) {
                        assertFalse(
                                "Created an unused colour chooser",
                                "Pick a Color".equals(((javax.swing.JDialog) window).getTitle()));
                    }
                }
            });
            SwingUtilities.invokeAndWait(() -> {
                expression = ui.getCurrentLogPanel();
                assertEquals("LEVEL >= WARN", expression.getIdentifier());
            });
            expect(expression, "slow", "failed");
            Files.writeString(first, line("ERROR", "retry") + line("INFO", "ok"), APPEND);
            expect(expression, "slow", "failed", "retry");
            SwingUtilities.invokeAndWait(() -> ui.openLogFile(second.toFile(), true));
            expect(expression, "slow", "failed", "retry", "remote");
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("second.log", ui.getCurrentLogPanel().getIdentifier());
                assertTrue(ui.isReading());
                ui.stopReading();
                assertFalse(ui.isReading());
            });
            Files.writeString(first, line("ERROR", "again"), APPEND);
            expect(expression, "slow", "failed", "retry", "remote", "again");
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (ui != null) {
                    ui.getSources().forEach(session -> session.shutdown());
                    ui.dispose();
                }
            });
            System.setProperty("user.home", originalHome);
        }
    }

    private static String line(String level, String message) {
        return "2026-12-15 12:00:00.000 " + level + " [main] example.App - " + message + "\n";
    }

    private void expect(LogPanel panel, String... messages) throws Exception {
        List<String> expected = List.of(messages);
        List<String> actual = new ArrayList<>();
        for (int attempt = 0; attempt < 100; attempt++) {
            SwingUtilities.invokeAndWait(() -> {
                LogPanel source = panel == null ? ui.getCurrentLogPanel() : panel;
                actual.clear();
                actual.addAll(source.getFilteredEvents().stream()
                        .map(row -> row.getLoggingEvent().m_message.split(" - ", 2)[1])
                        .collect(Collectors.toList()));
            });
            if (actual.equals(expected)) {
                return;
            }
            Thread.sleep(50);
        }
        assertEquals(expected, actual);
    }
}

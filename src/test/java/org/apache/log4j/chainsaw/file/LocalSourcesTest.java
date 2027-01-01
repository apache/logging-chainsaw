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

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocalSourcesTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Before
    public void needsShell() {
        Assume.assumeFalse(System.getProperty("os.name").startsWith("Windows"));
    }

    private static void await(String message, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!done.getAsBoolean()) {
            assertTrue(message, System.nanoTime() < deadline);
            Thread.sleep(20);
        }
    }

    private static TextLogSource choose(LogSources.Mode mode, String value, List<String> status) throws Exception {
        var source = new AtomicReference<TextLogSource>();
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LocalSources(null);
            panel.mode.setSelectedItem(mode);
            assertFalse(panel.follow.isEnabled());
            (mode == LogSources.Mode.FILE ? panel.path : panel.command).setText(value);
            assertTrue(panel.follow.isEnabled());
            source.set(panel.source(status::add));
        });
        return source.get();
    }

    @Test
    public void followsALocalFileAndStopsItsReader() throws Exception {
        var log = home.newFile("app's log.txt").toPath();
        Files.writeString(log, "first\n");
        var source = choose(LogSources.Mode.FILE, log.toString(), new CopyOnWriteArrayList<>());
        var messages = new CopyOnWriteArrayList<String>();
        source.addChainsawEventBatchListener(
                batch -> batch.forEach(event -> messages.add(String.valueOf(event.m_message))));
        source.start();
        try {
            await("existing line", () -> messages.contains("first"));
            assertEquals("Local running", source.getStreamStatus());
            Files.writeString(log, "second\n", java.nio.file.StandardOpenOption.APPEND);
            await("new line", () -> messages.contains("second"));
        } finally {
            source.shutdown();
        }
        assertEquals("Local stopped", source.getStreamStatus());
    }

    @Test
    public void stoppingACommandStopsItsChildren() throws Exception {
        var pid = home.getRoot().toPath().resolve("pid");
        var source = choose(
                LogSources.Mode.COMMAND,
                "sleep 300 & echo $! > " + RemoteHost.quote(pid.toString()) + "; wait",
                new CopyOnWriteArrayList<>());
        source.start();
        ProcessHandle child;
        try {
            await("child started", () -> pid.toFile().length() > 1);
            child = ProcessHandle.of(Long.parseLong(Files.readString(pid).strip()))
                    .orElseThrow();
        } finally {
            source.shutdown();
        }
        await("child stopped", () -> !child.isAlive());
    }

    @Test
    public void reportsAFailedCommandWithoutMentioningSsh() throws Exception {
        var status = new CopyOnWriteArrayList<String>();
        var source = choose(LogSources.Mode.COMMAND, "exit 3", status);
        source.start();
        await("command failed", () -> "Local failed".equals(source.getStreamStatus()));
        await("status reported", () -> status.stream().anyMatch(text -> text.contains("exited with status 3")));
        assertTrue(status.stream().noneMatch(text -> text.contains("SSH")));
    }

    @Test
    public void localSourcesAreDistinctFromSshSources() {
        var command = RemoteHost.journal(false, "api@1.service");
        var local = TextLogSource.local("This machine · api@1.service", command, true, ignored -> {});
        var again = TextLogSource.local("This machine · api@1.service", command, true, ignored -> {});
        var remote =
                TextLogSource.remote("SSH lab", command, new RemoteHost("lab", null)::command, true, ignored -> {});
        assertTrue(local.isJournal());
        assertEquals("This machine · api@1.service · systemd journal · api@1.service", local.getSourceLabel());
        assertTrue(local.matchesOpenSource(again, false));
        assertFalse(local.matchesOpenSource(remote, true));
        assertThrows(IllegalArgumentException.class, () -> TextLogSource.localCommand(" "));
    }
}

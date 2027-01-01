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
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DockerBookmarkTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private java.util.function.Supplier<ProcessBuilder> cli() throws Exception {
        var args = List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                Path.of(Fake.class
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI())
                        .toString(),
                Fake.class.getName(),
                home.getRoot().toString());
        return () -> new ProcessBuilder(new java.util.ArrayList<>(args));
    }

    public static class Fake {
        public static void main(String[] args) throws Exception {
            Path dir = Path.of(args[0]);
            if (args[1].equals("context") && args[2].equals("create")) {
                Files.writeString(
                        dir.resolve("created"), String.join(" ", List.of(args).subList(1, args.length)));
                Files.writeString(dir.resolve("contexts"), "work\tfalse\tssh://dev@workbox\n");
                return;
            }
            if (args[1].equals("context") && args[2].equals("ls")) {
                System.err.println("Warning: extra Docker CLI diagnostic");
                System.out.print(Files.readString(dir.resolve("contexts")));
                return;
            }
            Files.writeString(dir.resolve("discovery"), args[2]);
            if (args[2].equals("ssh-error")) {
                System.err.println("host: Permission denied (publickey). private-detail");
                System.exit(255);
            }
            if (args[2].equals("daemon")) {
                System.err.println("Cannot connect to the Docker daemon at unix:///var/run/docker.sock");
                System.exit(1);
            }
            if (args[2].equals("denied")) {
                System.err.println("permission denied while trying to connect");
                System.exit(1);
            }
            if (!args[1].equals("--context") || !List.of("local-dev", "work").contains(args[2])) System.exit(2);
            if (args[3].equals("ps")) {
                System.out.print(Files.readString(dir.resolve("ps")));
            } else if (args[3].equals("logs")) {
                Files.writeString(dir.resolve("args"), String.join(" ", args));
                String prefix = List.of(args).contains("--timestamps") ? "2026-12-26T14:10:01.123456789Z " : "";
                if (Files.exists(dir.resolve("live"))) {
                    for (int i = 0; i < 500 && !Files.exists(dir.resolve("emit")); i++) Thread.sleep(20);
                    System.out.println(prefix + "plain text");
                    for (int i = 0; i < 500 && !Files.exists(dir.resolve("apply")); i++) Thread.sleep(20);
                    System.out.println(prefix + "12:34:56|INFO|orders.Api|second");
                    return;
                }
                if (Files.exists(dir.resolve("output"))) {
                    System.out.print(Files.readString(dir.resolve("output")));
                    if (Files.exists(dir.resolve("failed"))) System.exit(1);
                    return;
                }
                if (Files.exists(dir.resolve("custom"))) {
                    System.out.println("12:34:56|INFO|orders.Api|first");
                    System.out.println("java.lang.IllegalStateException: failure");
                    System.out.println("\tat orders.Api.run(Api.java:42)");
                    return;
                }
                System.out.println(prefix + "INFO orders - Über");
                System.err.println(prefix + "WARN orders - late");
                if (List.of(args).contains("--follow")) {
                    for (int i = 0; i < 5000; i++) System.out.println(prefix + "INFO orders - row " + i);
                    Files.writeString(
                            dir.resolve("pid"),
                            Long.toString(ProcessHandle.current().pid()));
                    Thread.sleep(30000);
                }
            } else System.exit(3);
        }
    }

    @Test
    public void preservesOutOfOrderOutputAndCancelsScheduledRetry() throws Exception {
        Path dir = home.getRoot().toPath();
        var target = new DockerBookmark.Container("abc123\tapi-1\tapp:v1\trunning\t\t");
        var bookmark = new DockerBookmark("Orders", "local-dev", target, false, 125, true, "", "");
        var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = bookmark.source(cli(), target, ignored -> {});
        source.addChainsawEventBatchListener(rows::addAll);
        Files.writeString(
                dir.resolve("output"),
                "2026-12-26T14:10:02.000000000Z INFO orders - first\n"
                        + "2026-12-26T14:10:01.000000000Z INFO orders - second\n");
        source.start();
        try {
            await(() -> source.getStreamStatus().contains("retry"));
            assertEquals(2, rows.size());
            assertEquals("first", rows.remove().getMessageBody());
            assertEquals("second", rows.remove().getMessageBody());
        } finally {
            source.shutdown();
        }
        Files.delete(dir.resolve("args"));
        Thread.sleep(1250);
        assertFalse(Files.exists(dir.resolve("args")));
        assertFalse(source.isRunning());
    }

    @Test
    public void dockerTimeBelongsToTheFirstLineUnlessTheApplicationSuppliesADate() throws Exception {
        var target = new DockerBookmark.Container("abc123\tapi-1\tapp:v1\trunning\t\t");
        var bookmark = new DockerBookmark("Orders", "local-dev", target, false, 125, true, "", "");
        var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = bookmark.source(cli(), target, ignored -> {});
        source.addChainsawEventBatchListener(rows::addAll);
        Files.writeString(
                home.getRoot().toPath().resolve("output"),
                """
                2025-01-01T23:59:58.000000000Z startup
                2025-01-01T23:59:59.123456789Z ERROR orders - failed
                2025-01-02T00:00:00.000000000Z     at app.Main.run(Main.java:8)
                2025-01-02T00:00:01.000000000Z 01:00:01 [main] INFO orders - ready
                2025-01-02T00:00:02.000000000Z 2025-01-01T20:01:02Z [main] INFO orders - recorded
                """);
        source.start();
        try {
            await(() -> rows.size() >= 4);
            for (String expected : List.of(
                    "2025-01-01T23:59:58Z",
                    "2025-01-01T23:59:59.123456789Z",
                    "2025-01-02T00:00:01Z",
                    "2025-01-01T20:01:02Z")) {
                var event = rows.remove();
                assertEquals(java.time.Instant.parse(expected), event.m_timestamp);
                assertEquals(ChainsawLoggingEvent.TimeOrigin.RECORDED, event.timeOrigin);
            }
        } finally {
            source.shutdown();
        }
    }

    @Test
    public void resumesDockerFollowAtPhysicalLineBoundaryWithoutDroppingIdenticalNewEvents() throws Exception {
        Path dir = home.getRoot().toPath();
        String time = "2026-12-26T14:10:01.123456789Z";
        String row = time + " INFO orders - repeated\n";
        var target = new DockerBookmark.Container("abc123\tapi-1\tapp:v1\trunning\t\t");
        var bookmark = new DockerBookmark("Orders", "local-dev", target, false, 125, true, "", "");
        var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var status = new LinkedBlockingQueue<String>();
        var source = bookmark.source(cli(), target, status::add);
        source.addChainsawEventBatchListener(rows::addAll);
        Files.writeString(dir.resolve("output"), row.repeat(2));
        source.start();
        try {
            await(() -> rows.size() >= 2);
            assertEquals("repeated", rows.remove().getMessageBody());
            assertEquals("repeated", rows.remove().getMessageBody());
            assertTrue(Files.readString(dir.resolve("args")).contains("--timestamps"));
            await(() -> source.getStreamStatus().contains("retry"));
            Files.writeString(
                    dir.resolve("output"),
                    row.repeat(3)
                            + "2026-12-26T14:10:01.123456790Z ERROR orders - failed\n"
                            + "2026-12-26T14:10:01.123456791Z     at app.Main.run(Main.java:8)\n");
            await(() -> rows.size() >= 2);
            assertEquals("repeated", rows.remove().getMessageBody());
            assertTrue(rows.remove().getMessageBody().contains("failed\n    at app.Main"));
            assertTrue(rows.isEmpty());
            String command = Files.readString(dir.resolve("args"));
            assertTrue(command, command.contains("--since " + time));
            assertFalse(command.contains("--tail"));
            source.shutdown();
            Files.writeString(
                    dir.resolve("output"),
                    "2026-12-26T14:10:01.123456791Z     at app.Main.run(Main.java:8)\n"
                            + "2026-12-26T14:10:02.000000000Z INFO orders - back\n");
            source.reconnect();
            await(() -> !rows.isEmpty());
            assertEquals("back", rows.remove().getMessageBody());
            assertTrue(rows.isEmpty());
        } finally {
            source.shutdown();
        }
    }

    @Test
    public void offersFreshSshOnlyAfterFailureAndKeepsItForFollow() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.writeString(
                dir.resolve("contexts"), "remote\ttrue\tssh://dev@work\nlocal-dev\tfalse\tunix:///tmp/docker.sock\n");
        var command = cli();
        var pending = new LinkedBlockingQueue<DockerPicker>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var picker = new DockerPicker(command, remote -> {
                var fake = command.get();
                fake.command().addAll(List.of("--context", "local-dev", "ps"));
                return DockerBookmark.containers(fake, remote);
            });
            picker.load();
            pending.add(picker);
        });
        var picker = pending.take();
        await(() -> picker.context() != null);
        assertFalse(Files.exists(dir.resolve("discovery")));
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            assertFalse(picker.retry.isVisible());
            picker.refresh.doClick(0);
        });
        await(() -> picker.retry.isVisible());
        Files.writeString(dir.resolve("ps"), "abc123\tweb\tapp\trunning\t\t\n");
        javax.swing.SwingUtilities.invokeAndWait(() -> picker.retry.doClick(0));
        await(() -> picker.open.isEnabled());
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var selected = picker.selected();
            assertEquals("dev@work", ((RemoteHost) selected.remote).host());
            var args = picker.temporary().reader(command, selected).command();
            assertTrue(args.contains("ControlPath=none"));
            assertEquals("docker logs --tail 250 --timestamps --follow abc123", args.getLast());
            String time = "2026-12-26T14:10:02.000000000Z";
            assertEquals(
                    "docker logs --since " + time + " --timestamps --follow abc123",
                    picker.temporary().reader(command, selected, time).command().getLast());
            picker.contexts.setSelectedIndex(1);
            assertFalse(picker.retry.isVisible());
        });
        await(() -> picker.open.isEnabled());
        javax.swing.SwingUtilities.invokeAndWait(() -> assertNull(picker.selected().remote));
    }

    @Test
    public void emptyListingAndCancellationLeaveNoReader() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.writeString(dir.resolve("ps"), "");
        assertTrue(DockerBookmark.running(cli(), "local-dev").isEmpty());
        var builder = cli().get();
        builder.command().addAll(List.of("--context", "local-dev", "logs", "--follow"));
        var result = new LinkedBlockingQueue<Exception>();
        Thread thread = Thread.startVirtualThread(() -> {
            try {
                SourceDiscovery.list(builder, "failed");
            } catch (Exception ex) {
                result.add(ex);
            }
        });
        await(() ->
                Files.exists(dir.resolve("pid")) && dir.resolve("pid").toFile().length() > 0);
        long pid = Long.parseLong(Files.readString(dir.resolve("pid")));
        thread.interrupt();
        assertTrue(result.poll(3, TimeUnit.SECONDS) instanceof InterruptedException);
        await(() -> ProcessHandle.of(pid).isEmpty());
    }

    @Test
    public void separatesSshFromDaemonFailuresAndDoesNotLeakDetails() throws Exception {
        var ssh = assertThrows(java.io.IOException.class, () -> DockerBookmark.running(cli(), "ssh-error"));
        assertTrue(ssh.getMessage(), ssh.getMessage().contains("SSH"));
        assertFalse(ssh.getMessage().contains("private-detail"));
        var daemon = assertThrows(java.io.IOException.class, () -> DockerBookmark.running(cli(), "daemon"));
        assertTrue(daemon.getMessage().contains("daemon"));
        var missing = assertThrows(
                java.io.IOException.class,
                () -> DockerBookmark.running(() -> new ProcessBuilder("missing-chainsaw-docker-cli"), "work"));
        assertTrue(missing.getMessage().contains("PATH"));
    }

    @Test
    public void addingAnSshHostDoesNotConnectOrSwitchTheDefaultContext() throws Exception {
        var dir = home.getRoot().toPath();
        var command = cli();
        for (String invalid : List.of("-oProxyCommand", "ssh://example", "a@b@c", "a/b", "dev:password@box", "x,y")) {
            assertThrows(IllegalArgumentException.class, () -> DockerBookmark.createContext(command, "work", invalid));
        }
        assertFalse(Files.exists(dir.resolve("created")));
        var pending = new LinkedBlockingQueue<DockerPicker>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var picker = new DockerPicker(command);
            picker.loadContexts("work", "dev@workbox");
            pending.add(picker);
        });
        var picker = pending.take();
        await(() -> picker.context() != null && "work".equals(picker.context().name()));
        assertEquals("context create work --docker host=ssh://dev@workbox", Files.readString(dir.resolve("created")));
        assertFalse(Files.exists(dir.resolve("discovery")));
        Files.writeString(dir.resolve("ps"), "abc123\tapi-1\tapp:v1\trunning\t\t\n");
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            assertEquals("Connect", picker.refresh.getText());
            picker.refresh.doClick(0);
        });
        await(() -> picker.table.getRowCount() == 1);
        assertEquals("work", Files.readString(dir.resolve("discovery")));
    }

    @Test
    public void pickerRequiresExplicitRemoteAccessAndFiltersLocalResultsWithoutSaving() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.writeString(
                dir.resolve("contexts"), "remote\ttrue\tssh://host\nlocal-dev\tfalse\tunix:///tmp/docker.sock\n");
        Files.writeString(
                dir.resolve("ps"),
                "abc123\tapi-1\tapp:v1\trunning\tshop\tapi\n" + "def456\tdb-1\tdb:v1\trunning\tbilling\tdb\n");
        var command = cli();
        var pending = new LinkedBlockingQueue<DockerPicker>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var picker = new DockerPicker(() -> {
                assertFalse(javax.swing.SwingUtilities.isEventDispatchThread());
                return command.get();
            });
            picker.load();
            pending.add(picker);
        });
        var picker = pending.take();
        await(() -> picker.contexts.getItemCount() == 2);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            assertFalse(Files.exists(dir.resolve("discovery")));
            assertFalse(picker.open.isEnabled());
            picker.contexts.setSelectedIndex(1);
        });
        await(() -> picker.table.getRowCount() == 2);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            picker.search.setText("BILLING");
            assertEquals(1, picker.table.getRowCount());
            assertEquals("def456", picker.selected().id);
            var source = picker.temporary();
            assertTrue(source.follow);
            assertEquals("db-1", source.target);
            assertEquals("local-dev", source.context);
            assertFalse(Files.exists(dir.resolve(source.name + ".properties")));
            picker.search.setText("not-found");
            assertFalse(picker.open.isEnabled());
            picker.contexts.setSelectedIndex(0);
            assertEquals(0, picker.table.getRowCount());
        });
        assertEquals("local-dev", Files.readString(dir.resolve("discovery")));
    }

    private static void await(java.util.function.BooleanSupplier ready) throws Exception {
        var result = new java.util.concurrent.atomic.AtomicBoolean();
        for (int i = 0; i < 200; i++) {
            javax.swing.SwingUtilities.invokeAndWait(() -> result.set(ready.getAsBoolean()));
            if (result.get()) return;
            Thread.sleep(25);
        }
        fail("Timed out waiting for Docker");
    }

    @Test
    public void listsContextsWithoutConnectingAndDistinguishesDaemonErrors() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.writeString(
                dir.resolve("contexts"), "remote\ttrue\tssh://host\nlocal-dev\tfalse\tunix:///tmp/docker.sock\n");
        var contexts = DockerBookmark.contexts(cli());
        assertEquals(2, contexts.size());
        assertTrue(contexts.getFirst().current());
        assertFalse(contexts.getFirst().local());
        assertTrue(contexts.getLast().local());
        assertFalse(Files.exists(dir.resolve("discovery")));
        var denied = assertThrows(java.io.IOException.class, () -> DockerBookmark.running(cli(), "denied"));
        assertTrue(denied.getMessage().contains("permission"));
        var offline = assertThrows(java.io.IOException.class, () -> DockerBookmark.running(cli(), "other"));
        assertTrue(offline.getMessage().contains("daemon"));
    }

    @Test
    public void resolvesReplacementsAndNeverPicksAnArbitraryReplica() throws Exception {
        Path dir = home.getRoot().toPath();
        String one = "abc123\tapi-1\tapp:v1\trunning\tshop\tapi\n";
        String two = one.replace("abc123", "def456").replace("api-1", "api-2");
        Files.writeString(dir.resolve("ps"), one);
        var first = DockerBookmark.running(cli(), "local-dev").get(0);
        var bookmark = new DockerBookmark("Orders", "local-dev", first, true, 250, false, "", "");
        bookmark.save(dir);
        var restored = DockerBookmark.load(dir, "Orders");
        Files.writeString(dir.resolve("ps"), two);
        assertEquals("def456", restored.matches(cli()).get(0).id);
        Files.writeString(dir.resolve("ps"), one + two);
        assertEquals(2, restored.matches(cli()).size());
        Files.writeString(dir.resolve("ps"), "");
        assertTrue(restored.matches(cli()).isEmpty());
        assertFalse(Files.readString(dir.resolve("Orders.properties")).contains("abc123"));
        assertThrows(IllegalArgumentException.class, () -> DockerBookmark.load(dir, "../escape"));
    }

    @Test
    public void appliesLayoutToNewLinesWhileFollowing() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.createFile(dir.resolve("live"));
        var target = new DockerBookmark.Container("abc123\tapi-1\tapp:v1\trunning\t\t");
        var bookmark = new DockerBookmark("Orders", "local-dev", target, false, 125, true, "", "");
        var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var status = new LinkedBlockingQueue<String>();
        var source = bookmark.source(cli(), target, status::add);
        source.addChainsawEventBatchListener(rows::addAll);
        source.start();
        try {
            assertTrue(source.getStreamStatus().contains("Waiting for output"));
            Files.createFile(dir.resolve("emit"));
            await(() -> status.stream().anyMatch(text -> text.contains("No logger detected")));
            assertEquals("plain text", rows.remove().getMessageBody());
            source.setLayout(JavaLayout.compile(JavaLayout.Dialect.LOG4J2, "%d{HH:mm:ss}|%level|%logger|%msg%n"));
            Files.createFile(dir.resolve("apply"));
            await(() -> source.getStreamStatus().contains("retry"));
            assertEquals("orders.Api", rows.remove().m_logger);
            assertTrue(status.stream().anyMatch(text -> text.contains("Some lines without a logger")));
        } finally {
            source.shutdown();
        }
    }

    @Test
    public void distinguishesEmptyOutputFromDockerErrors() throws Exception {
        checkOutput("", "No output");
        Files.createFile(home.getRoot().toPath().resolve("failed"));
        checkOutput("daemon unavailable\n", "Docker failed");
    }

    @Test
    public void keepsRawLinesAndOnlyListsApplicationLoggers() throws Exception {
        String json =
                """
                {"@timestamp":"2026-12-22T09:00:00Z","log.level":"INFO","log.logger":"orders.Api","message":"ready"}
                """;
        checkOutput("plain text\n", "No logger detected", "plain text");
        checkOutput(json, "Logger detected", "ready");
        checkOutput("plain text\n" + json, "Some lines without a logger", "plain text", "ready");
    }

    private void checkOutput(String output, String expected, String... messages) throws Exception {
        Files.writeString(home.getRoot().toPath().resolve("output"), output);
        var target = new DockerBookmark.Container("abc123\tapi-1\tapp:v1\trunning\t\t");
        var bookmark = new DockerBookmark("Orders", "local-dev", target, false, 125, false, "", "");
        var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var status = new LinkedBlockingQueue<String>();
        var source = bookmark.source(cli(), target, status::add);
        source.addChainsawEventBatchListener(rows::addAll);
        source.start();
        try {
            await(() -> !source.isRunning());
            assertTrue(source.getStreamStatus(), source.getStreamStatus().contains(expected));
            if (expected.equals("Docker failed")) {
                assertTrue(status.stream().anyMatch(text -> text.contains("Docker logs exited with status 1")));
                assertFalse(source.getStreamStatus().contains("No output"));
                return;
            }
            assertEquals(messages.length, rows.size());
            for (String message : messages) {
                var event = rows.remove();
                assertEquals(message, event.getMessageBody());
                assertEquals(message.equals("ready") ? "orders.Api" : "", event.m_logger);
            }
        } finally {
            source.shutdown();
        }
    }

    @Test
    public void readsBothStreamsTwiceAndStopsOnlyTheReader() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.writeString(dir.resolve("ps"), "abc123\tapi-1\tapp:v1\trunning\t\t\n");
        var target = DockerBookmark.running(cli(), "local-dev").get(0);
        for (boolean follow : List.of(false, true)) {
            var bookmark = new DockerBookmark("Orders", "local-dev", target, false, 125, follow, "", "");
            var done = new LinkedBlockingQueue<String>();
            var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
            var source = bookmark.source(cli(), target, done::add);
            source.addChainsawEventBatchListener(rows::addAll);
            source.start();
            try {
                assertEquals("Über", rows.poll(6, TimeUnit.SECONDS).getMessageBody());
                assertEquals("late", rows.poll(6, TimeUnit.SECONDS).getMessageBody());
                assertTrue(source.getSourceLabel().contains("local-dev"));
                assertFalse(source.getStreamStatus().contains("SSH"));
                assertTrue(Files.readString(dir.resolve("args"))
                        .endsWith("--context local-dev logs --tail 125 " + (follow ? "--timestamps --follow " : "")
                                + "abc123"));
                if (follow) {
                    for (int i = 0; i < 5000; i++)
                        assertEquals("row " + i, rows.poll(6, TimeUnit.SECONDS).getMessageBody());
                    long pid = Long.parseLong(Files.readString(dir.resolve("pid")));
                    source.shutdown();
                    ProcessHandle.of(pid).ifPresent(process -> process.onExit()
                            .orTimeout(5, TimeUnit.SECONDS)
                            .join());
                } else assertNotNull(done.poll(5, TimeUnit.SECONDS));
            } finally {
                source.shutdown();
            }
        }
    }

    @Test
    public void savedLayoutSurvivesContainerReplacement() throws Exception {
        Path dir = home.getRoot().toPath();
        Files.createFile(dir.resolve("custom"));
        Files.writeString(dir.resolve("ps"), "abc123\tapi-1\tapp:v1\trunning\t\t\n");
        var target = DockerBookmark.running(cli(), "local-dev").get(0);
        new DockerBookmark(
                        "Orders",
                        "local-dev",
                        target,
                        false,
                        125,
                        false,
                        "LOG4J2",
                        "%d{HH:mm:ss}|%level|%logger|%msg%n")
                .save(dir);
        Files.writeString(dir.resolve("ps"), "def456\tapi-1\tapp:v2\trunning\t\t\n");
        var restored = DockerBookmark.load(dir, "Orders");
        var rows = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = restored.source(cli(), restored.matches(cli()).get(0), text -> {});
        source.addChainsawEventBatchListener(rows::addAll);
        source.start();
        try {
            var row = rows.poll(5, TimeUnit.SECONDS);
            assertEquals("orders.Api", row.m_logger);
            assertTrue(row.getMessageBody().contains("Api.java:42"));
            assertTrue(Files.readString(dir.resolve("args")).endsWith("def456"));
        } finally {
            source.shutdown();
        }
    }

    @Test
    public void rejectsUnknownContextsAndInvalidBounds() throws Exception {
        var command = cli();
        assertThrows(IllegalArgumentException.class, () -> DockerBookmark.running(command, "--help"));
        assertThrows(java.io.IOException.class, () -> DockerBookmark.running(command, "other"));
        assertThrows(
                java.io.IOException.class,
                () -> DockerBookmark.running(() -> new ProcessBuilder(home.getRoot() + "/nonexistent"), "local-dev"));
        var target = new DockerBookmark.Container("abc123\tapi-1\tapp:v1\trunning\t\t");
        assertThrows(
                IllegalArgumentException.class,
                () -> new DockerBookmark("Orders", "local-dev", target, false, 10001, true, "", ""));
    }
}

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class GitHubJobTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private ProcessBuilder cli() {
        return new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                Fake.class.getName(),
                home.getRoot().toString());
    }

    public static class Fake {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var flags = List.of(args).subList(1, args.length);
            Files.writeString(dir.resolve("calls"), String.join(" ", flags));
            if (flags.contains("457")) {
                System.err.println("private diagnostic");
                System.exit(1);
            }
            if (flags.contains("458")) {
                Files.writeString(
                        dir.resolve("pid"),
                        Long.toString(ProcessHandle.current().pid()));
                System.out.println("build\tTest\t2026-12-01T10:00:00.000Z INFO shop.Cart - started");
                Thread.sleep(60_000);
                return;
            }
            if (flags.contains("459")) {
                System.out.println(
                        "build\tTest\t2026-12-01T10:00:00.000Z java.lang.IllegalStateException: missing cart");
                System.out.println("build\tDeploy\t2026-12-01T10:00:01.000Z     at shop.Cart.pay(Cart.java:7)");
                System.out.println("no prefix here");
                System.out.println("build\tDeploy\t2026-12-01T10:00:02.0000000Z");
                return;
            }
            System.out.println("build\tTest\t2026-12-01T10:00:00.000Z java.lang.IllegalStateException: missing cart");
            System.out.println("build\tTest\t2026-12-01T10:00:00.001Z     at shop.Cart.pay(Cart.java:7)");
        }
    }

    private TextLogSource open(String id, List<String> statuses, LinkedBlockingQueue<ChainsawLoggingEvent> events) {
        var source = new GitHubJob(this::cli).stream(new GitHubJob.Job("example/shop", id), statuses::add);
        source.addChainsawEventBatchListener(events::addAll);
        source.start();
        return source;
    }

    private static void awaitEnd(TextLogSource source) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (source.isRunning() && System.nanoTime() < end) Thread.sleep(10);
        assertFalse(source.isRunning());
    }

    @Test
    public void readsOneCompletedJobAsASnapshot() throws Exception {
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("456", new ArrayList<>(), events);
        assertEquals("GitHub job · example/shop · 456", source.getSourceLabel());
        assertFalse(source.isLive());
        assertFalse(source.canReconnect());
        var event = events.poll(10, TimeUnit.SECONDS);
        assertNotNull(event);
        assertEquals(Level.ERROR, event.m_level);
        assertEquals(
                "java.lang.IllegalStateException: missing cart\n    at shop.Cart.pay(Cart.java:7)", event.m_message);
        assertEquals(Instant.parse("2026-12-01T10:00:00.000Z"), event.m_timestamp);
        assertEquals("build", event.getProperty("JOB"));
        assertEquals("Test", event.getProperty("STEP"));
        awaitEnd(source);
        assertTrue(events.isEmpty());
        assertEquals("GitHub ended", source.getStreamStatus());
        assertEquals(
                "run view --job 456 --log --repo example/shop",
                Files.readString(home.getRoot().toPath().resolve("calls")));
    }

    @Test
    public void neverJoinsAStackFrameAcrossStepsAndKeepsUnrecognisedLines() throws Exception {
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("459", new ArrayList<>(), events);
        awaitEnd(source);
        var all = new ArrayList<>(events);
        assertEquals(4, all.size());
        assertEquals("java.lang.IllegalStateException: missing cart", all.get(0).m_message);
        assertEquals("Test", all.get(0).getProperty("STEP"));
        assertEquals("    at shop.Cart.pay(Cart.java:7)", all.get(1).m_message);
        assertEquals("Deploy", all.get(1).getProperty("STEP"));
        assertEquals("no prefix here", all.get(2).m_message);
        assertEquals("", all.get(3).m_message);
        assertEquals(Instant.parse("2026-12-01T10:00:02Z"), all.get(3).m_timestamp);
    }

    @Test
    public void reportsAFailedReadWithoutTheDiagnosticOrTheCommand() throws Exception {
        var statuses = new ArrayList<String>();
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("457", statuses, events);
        awaitEnd(source);
        assertEquals("GitHub failed", source.getStreamStatus());
        assertTrue(events.isEmpty());
        assertEquals(
                "Cannot read GitHub job · example/shop · 457. gh run view exited with status 1."
                        + " Check that the job has finished, the repository, the job ID and your access.",
                statuses.getLast());
    }

    @Test
    public void reportsAMissingCli() throws Exception {
        var statuses = new ArrayList<String>();
        var source = new GitHubJob(() -> new ProcessBuilder(
                        home.getRoot().toPath().resolve("absent").toString()))
                .stream(new GitHubJob.Job("example/shop", "456"), statuses::add);
        source.start();
        awaitEnd(source);
        assertEquals(
                "Cannot read GitHub job · example/shop · 456. Cannot start gh."
                        + " Check that the GitHub CLI is on PATH.",
                statuses.getLast());
    }

    @Test
    public void closingStopsAnActiveRead() throws Exception {
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("458", new ArrayList<>(), events);
        assertNotNull(events.poll(10, TimeUnit.SECONDS));
        source.shutdown();
        var process = ProcessHandle.of(
                Long.parseLong(Files.readString(home.getRoot().toPath().resolve("pid"))));
        if (process.isPresent()) process.get().onExit().get(3, TimeUnit.SECONDS);
        assertFalse(source.isRunning());
    }

    @Test
    public void validatesTheRepositoryAndTheJobId() {
        for (String repository : new String[] {
            "", "shop", "-R/shop", "example/", "example/my shop", "a/b/c", ".example/shop", "example/shop?x"
        }) {
            try {
                new GitHubJob.Job(repository, "456");
                fail(repository);
            } catch (IllegalArgumentException expected) {
                assertEquals("Enter the repository as owner/name.", expected.getMessage());
            }
        }
        for (String id : new String[] {"", "--log", "45 6", "4a"}) {
            try {
                new GitHubJob.Job("example/shop", id);
                fail(id);
            } catch (IllegalArgumentException expected) {
                assertEquals("Enter the job ID as a number.", expected.getMessage());
            }
        }
    }

    @Test
    public void bookmarkKeepsTheRepositoryAndTheJobId() throws Exception {
        var library = new BookmarkLibrary(home.getRoot().toPath());
        var job = new GitHubJob.Job("example/shop", "456");
        library.addGitHubJob("Failed build", job);
        var entry = library.entries().getFirst();
        assertEquals("Failed build", entry.name);
        assertEquals("GitHub", entry.type);
        assertEquals("example/shop · 456", entry.target);
        assertEquals(job, entry.githubJob);
        assertFalse(entry.follow);
        assertTrue(entry.available());
        Files.writeString(home.getRoot().toPath().resolve("github").resolve("Broken.properties"), "id=x\n");
        assertFalse(library.entries().stream()
                .filter(e -> e.name.equals("Broken"))
                .findFirst()
                .orElseThrow()
                .available());
    }
}

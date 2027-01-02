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

public class CloudWatchLogsTest {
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
            Files.writeString(
                    dir.resolve("pid"), Long.toString(ProcessHandle.current().pid()));
            System.err.println("private diagnostic");
            if (flags.contains("denied")) System.exit(254);
            if (flags.contains("worker")) {
                System.out.println("2026-12-01T10:00:00.000000+00:00 worker java.lang.IllegalStateException: missing");
                System.out.println("2026-12-01T10:00:00.000000+00:00 worker \tat shop.Cart.pay(Cart.java:7)");
                System.out.println("2026-12-01T10:00:01.500000+00:00 worker plain message");
                System.out.println("no prefix here");
            } else {
                System.out.println(
                        "2026-12-01T10:00:00.000000+00:00 api-1 2026-12-01 10:00:00.000 [main] ERROR shop.Cart - denied");
            }
            Thread.sleep(60_000);
        }
    }

    private TextLogSource open(String stream, List<String> statuses, LinkedBlockingQueue<ChainsawLoggingEvent> events) {
        var source = new CloudWatchLogs(this::cli)
                .stream(new CloudWatchLogs.Target("eu-west-1", "/shop/api", stream), statuses::add);
        source.addChainsawEventBatchListener(events::addAll);
        source.start();
        return source;
    }

    private void assertChildExited() throws Exception {
        var process = ProcessHandle.of(
                Long.parseLong(Files.readString(home.getRoot().toPath().resolve("pid"))));
        if (process.isPresent()) process.get().onExit().get(3, TimeUnit.SECONDS);
    }

    @Test
    public void followsOneStreamAndStopsTheProcessWhileIdle() throws Exception {
        var statuses = new ArrayList<String>();
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("api-1", statuses, events);
        assertEquals("AWS logs · eu-west-1 · /shop/api · api-1", source.getSourceLabel());
        assertTrue(source.isLive());
        assertFalse(source.canReconnect());
        try {
            var event = events.poll(10, TimeUnit.SECONDS);
            assertNotNull(event);
            assertEquals("api-1", event.getProperty("STREAM"));
            assertEquals("shop.Cart", event.m_logger);
            assertEquals(Level.ERROR, event.m_level);
            assertEquals("denied", event.getMessageBody());
            assertEquals("AWS running", source.getStreamStatus());
            assertTrue(events.isEmpty());
        } finally {
            source.shutdown();
        }
        assertChildExited();
        assertFalse(source.isRunning());
        assertEquals("AWS stopped", source.getStreamStatus());
        assertTrue(statuses.stream().noneMatch(status -> status.contains("private diagnostic")));
        assertEquals(
                "logs tail /shop/api --region eu-west-1 --log-stream-names api-1 --since 5m --follow"
                        + " --format detailed --no-cli-pager --color off",
                Files.readString(home.getRoot().toPath().resolve("calls")));
    }

    @Test
    public void keepsExceptionsTogetherAndUsesCloudWatchTimeForPlainLines() throws Exception {
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("worker", new ArrayList<>(), events);
        try {
            var thrown = events.poll(10, TimeUnit.SECONDS);
            assertNotNull(thrown);
            assertEquals("java.lang.IllegalStateException: missing\n\tat shop.Cart.pay(Cart.java:7)", thrown.m_message);
            assertEquals(Instant.parse("2026-12-01T10:00:00Z"), thrown.m_timestamp);
            assertEquals("worker", thrown.getProperty("STREAM"));
            var plain = events.poll(10, TimeUnit.SECONDS);
            assertNotNull(plain);
            assertEquals("plain message", plain.m_message);
            assertEquals(Instant.parse("2026-12-01T10:00:01.500Z"), plain.m_timestamp);
            var whole = events.poll(10, TimeUnit.SECONDS);
            assertNotNull(whole);
            assertEquals("no prefix here", whole.m_message);
        } finally {
            source.shutdown();
        }
        assertChildExited();
    }

    @Test
    public void reportsAFailedCommandWithoutRetryOrDiagnostic() throws Exception {
        var statuses = new ArrayList<String>();
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var source = open("denied", statuses, events);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (source.isRunning() && System.nanoTime() < end) Thread.sleep(10);
        assertFalse(source.isRunning());
        assertEquals("AWS failed", source.getStreamStatus());
        assertTrue(events.isEmpty());
        assertEquals(
                "Cannot read AWS logs · eu-west-1 · /shop/api · denied. aws logs tail exited with status 254."
                        + " Check the region, the log group, the log stream and your access.",
                statuses.getLast());
    }

    @Test
    public void reportsAMissingCli() throws Exception {
        var statuses = new ArrayList<String>();
        var source = new CloudWatchLogs(() -> new ProcessBuilder(
                        home.getRoot().toPath().resolve("absent").toString()))
                .stream(new CloudWatchLogs.Target("eu-west-1", "/shop/api", "api-1"), statuses::add);
        source.start();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (source.isRunning() && System.nanoTime() < end) Thread.sleep(10);
        assertEquals(
                "Cannot read AWS logs · eu-west-1 · /shop/api · api-1. Cannot start aws."
                        + " Check that the AWS CLI is on PATH.",
                statuses.getLast());
    }

    @Test
    public void validatesRegionGroupAndStream() {
        String[][] invalid = {
            {"", "/shop/api", "api-1", "Enter the region, such as eu-west-1."},
            {"--profile", "/shop/api", "api-1", "Enter the region, such as eu-west-1."},
            {"EU West", "/shop/api", "api-1", "Enter the region, such as eu-west-1."},
            {"eu-west-1", " ", "api-1", "Check the log group name."},
            {"eu-west-1", "--follow", "api-1", "Check the log group name."},
            {"eu-west-1", "/shop/api:*", "api-1", "Check the log group name."},
            {"eu-west-1", "/shop/api", "", "Check the log stream name."},
            {"eu-west-1", "/shop/api", "-x", "Check the log stream name."},
            {"eu-west-1", "/shop/api", "api:1", "Check the log stream name."},
            {"eu-west-1", "/shop/api", "api*", "Check the log stream name."}
        };
        new CloudWatchLogs.Target("eu-west-1", "/aws/lambda/shop_api#1", "2026/12/01/[$LATEST]abc def");
        for (String[] values : invalid) {
            try {
                new CloudWatchLogs.Target(values[0], values[1], values[2]);
                fail(String.join(" ", values));
            } catch (IllegalArgumentException expected) {
                assertEquals(values[3], expected.getMessage());
            }
        }
    }

    @Test
    public void bookmarkKeepsTheRegionGroupAndStream() throws Exception {
        var library = new BookmarkLibrary(home.getRoot().toPath());
        var target = new CloudWatchLogs.Target("eu-west-1", "/shop/api", "api-1");
        library.addCloudWatch("Shop API", target);
        var entry = library.entries().getFirst();
        assertEquals("Shop API", entry.name);
        assertEquals("AWS", entry.type);
        assertEquals("eu-west-1 · /shop/api · api-1", entry.target);
        assertEquals(target, entry.cloudWatch);
        assertTrue(entry.follow);
        assertTrue(entry.available());
        Files.writeString(home.getRoot().toPath().resolve("aws").resolve("Broken.properties"), "region=eu-west-1\n");
        assertFalse(library.entries().stream()
                .filter(e -> e.name.equals("Broken"))
                .findFirst()
                .orElseThrow()
                .available());
    }
}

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
package org.apache.log4j.chainsaw.source;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.rule.ExpressionRule;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TextLogSourceTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final BlockingQueue<String> rows = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> status = new LinkedBlockingQueue<>();
    private TextLogSource session;

    private void start(TextLogSource source) {
        session = source;
        session.addChainsawEventBatchListener(events -> events.forEach(event -> rows.add(event.m_message)));
        session.start();
    }

    @After
    public void stop() {
        if (session != null) {
            session.shutdown();
        }
    }

    @Test
    public void resetPreservesMidnightAcrossLiveLayoutChange() throws Exception {
        Path path = folder.newFile("switch.log").toPath();
        Files.writeString(path, "23:59:59.900 INFO|app.Api|before\n");
        var input = new TextLogSource(path, true, status::add);
        input.setLayout(JavaLayout.compile(JavaLayout.Dialect.LOG4J2, "%d{HH:mm:ss.SSS} %p|%c|%m"));
        BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
        input.addChainsawEventBatchListener(events::addAll);
        start(input);
        var first = events.poll(5, SECONDS);
        assertNotNull(first);
        input.setLayout(null);
        Files.writeString(path, "00:00:00.100 [main] INFO app.Api - after\n", APPEND);
        var second = events.poll(5, SECONDS);
        assertNotNull(second);
        assertEquals(first.m_timestamp.plusMillis(200), second.m_timestamp);
    }

    @Test
    public void recordedTimesAndAmbiguousLinesDoNotAdvanceTheLocalClock() {
        var parser = new TextLogParser("");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        parser.accept("23:59:59.900 [main] INFO app.core - before", events);
        parser.accept("2024-01-02T03:04:05+02:00 [main] WARN app.core - offset", events);
        parser.accept("{\"__REALTIME_TIMESTAMP\":\"1704067200000000\",\"MESSAGE\":\"23:59:59 journal\"}", events);
        var docker = "12:00:00 [main] INFO app.core - docker".getBytes(StandardCharsets.UTF_8);
        var recorded = Instant.parse("2024-02-01T04:05:06Z");
        parser.accept(docker, 0, docker.length, events, recorded);
        String ambiguous = "Jan 01 00:00:00 host app[1]: no year or zone";
        parser.accept(ambiguous, events);
        parser.accept("00:00:00.100 [main] INFO app.core - after", events);
        parser.finish(events);
        assertEquals(6, events.size());
        assertEquals(Instant.parse("2024-01-02T01:04:05Z"), events.get(1).m_timestamp);
        assertEquals(Instant.parse("2024-01-01T00:00:00Z"), events.get(2).m_timestamp);
        assertEquals(recorded, events.get(3).m_timestamp);
        assertEquals(ambiguous, events.get(4).m_message);
        assertEquals(ChainsawLoggingEvent.TimeOrigin.RECEIVED, events.get(4).timeOrigin);
        assertEquals(events.getFirst().m_timestamp.plusMillis(200), events.getLast().m_timestamp);
    }

    @Test
    public void midnightUsesOnlyMatchedLayoutRows() {
        var layout = JavaLayout.compile(JavaLayout.Dialect.LOGBACK, "%d{HH:mm:ss.SSS} %p|%c|%m");
        var parser = new TextLogParser("", layout);
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        parser.accept("23:59:59.900 INFO|app.Api|before", events);
        parser.finish(events);
        parser.accept("12:00:00.000 malformed", events);
        parser.accept("00:00:00.100 INFO|app.Api|after", events);
        parser.finish(events);
        assertEquals(3, events.size());
        assertEquals("12:00:00.000 malformed", events.get(1).m_message);
        assertEquals(events.getFirst().m_timestamp.plusMillis(200), events.getLast().m_timestamp);
        var separate = new TextLogParser("", layout);
        separate.accept("00:00:00.100 INFO|app.Api|separate", events);
        separate.finish(events);
        assertEquals(
                events.get(2)
                        .m_timestamp
                        .atZone(ZoneId.systemDefault())
                        .minusDays(1)
                        .toInstant(),
                events.getLast().m_timestamp);
    }

    @Test
    public void clockOnlyMidnightInFileAndCommand() throws Exception {
        Path path = folder.newFile("midnight.log").toPath();
        Files.writeString(
                path,
                """
                23:59:59.900 [main] INFO app.core - before
                00:00:00.100 [main] INFO app.core - after
                23:59:59.950 [main] INFO app.core - late
                00:00:00.050 [main] INFO app.core - earlier
                """);
        for (var input : List.of(new TextLogSource(path, false, status::add), testCommand(path.toString()))) {
            BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
            input.addChainsawEventBatchListener(events::addAll);
            start(input);
            var first = events.poll(5, SECONDS);
            assertNotNull(first);
            for (long delta : new long[] {200, 50, 150}) {
                var next = events.poll(5, SECONDS);
                assertNotNull(next);
                assertEquals(first.m_timestamp.plusMillis(delta), next.m_timestamp);
                assertEquals(ChainsawLoggingEvent.TimeOrigin.LOCAL, next.timeOrigin);
            }
        }
    }

    @Test
    public void containerParsingKeepsServiceBoundariesAndRejectsAmbiguousLines() {
        var parser = new TextLogParser("");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        parser.accept("api  | ERROR app - failed", events);
        parser.accept("worker |     at other.Main.run(Main.java:5)", events);
        parser.accept("db | {\"log.level\":\"info\",\"log.logger\":\"db\",\"message\":\"ready\"}", events);
        var recorded = Instant.parse("2026-01-02T03:04:05Z");
        byte[] line = "level=error msg=\"not available\" logger=app".getBytes(StandardCharsets.UTF_8);
        parser.accept(line, 0, line.length, events, recorded);
        var plain = List.of("not a service | text", "level=info msg=\"missing quote", "cost=7 msg=alone", "a|b");
        plain.forEach(text -> parser.accept(text, events));
        parser.finish(events);
        assertEquals(4 + plain.size(), events.size());
        assertEquals("failed", events.get(0).getMessageBody());
        assertEquals("worker", events.get(1).getProperty("SERVICE"));
        assertEquals("ready", events.get(2).getMessageBody());
        assertEquals("db", events.get(2).getProperty("SERVICE"));
        assertTrue(events.get(2).getOriginalMessage().startsWith("db | {"));
        assertEquals(recorded, events.get(3).m_timestamp);
        assertEquals("app", events.get(3).m_logger);
        assertEquals(Level.ERROR, events.get(3).m_level);
        assertEquals(
                plain,
                events.subList(4, events.size()).stream()
                        .map(ChainsawLoggingEvent::getMessageBody)
                        .toList());
    }

    @Test
    public void detectsOriginalComposeExampleInFilesAndCommands() throws Exception {
        String line =
                "\033[36mapp_1                        |\033[0m 2023-01-09 19:59:02,911 DEBUG [org.apa.cam.pro.FilterProcessor]-{Camel (camel-1) thread #20 - Split}-Filter matches: true for exchange: Exchange[1B8CEEBBF0626A1-0000000000000007]";
        var file = folder.newFile("camel.log").toPath();
        Files.writeString(file, line + "\n");
        for (var input : List.of(new TextLogSource(file, false, status::add), testCommand(file.toString()))) {
            var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
            input.addChainsawEventBatchListener(events::addAll);
            start(input);
            try {
                var event = events.poll(5, SECONDS);
                assertNotNull(event);
                assertEquals("app_1", event.getProperty("SERVICE"));
                assertEquals(Level.DEBUG, event.m_level);
                assertEquals("org.apa.cam.pro.FilterProcessor", event.m_logger);
                assertEquals("Camel (camel-1) thread #20 - Split", event.m_threadName);
                assertEquals(
                        LocalDateTime.parse("2023-01-09T19:59:02.911")
                                .atZone(ZoneId.systemDefault())
                                .toInstant(),
                        event.m_timestamp);
                assertEquals(
                        "Filter matches: true for exchange: Exchange[1B8CEEBBF0626A1-0000000000000007]",
                        event.getMessageBody());
                assertEquals(line, event.getOriginalMessage());
            } finally {
                input.shutdown();
            }
        }
    }

    @Test
    public void readsComposeAndLogfmtFromFilesAndCommands() throws Exception {
        String first = "\033[32mapi-1  |\033[0m \033[31mERROR\033[0m shop.Cart - denied";
        String second = "music-2 | time=\"2025-01-02T03:04:05Z\" level=warn msg=\"scan \\\"aborted\\\"\" count=42";
        var file = folder.newFile("compose.log").toPath();
        Files.writeString(file, first + "\napi-1  |     at shop.Cart.pay(Cart.java:7)\n" + second + "\nplain\n");
        for (var input :
                List.of(new TextLogSource(file, false, status::add), testCommand("SSH demo", file.toString()))) {
            var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
            input.addChainsawEventBatchListener(events::addAll);
            start(input);
            try {
                var error = events.poll(5, SECONDS);
                assertNotNull(error);
                assertEquals("api-1", error.getProperty("SERVICE"));
                assertEquals(Level.ERROR, error.m_level);
                assertEquals("shop.Cart", error.m_logger);
                assertEquals("denied\n    at shop.Cart.pay(Cart.java:7)", error.getMessageBody());
                assertEquals(first + "\napi-1  |     at shop.Cart.pay(Cart.java:7)", error.getOriginalMessage());
                var warning = events.poll(5, SECONDS);
                assertEquals("music-2", warning.getProperty("SERVICE"));
                assertEquals(Level.WARN, warning.m_level);
                assertEquals(Instant.parse("2025-01-02T03:04:05Z"), warning.m_timestamp);
                assertEquals("scan \"aborted\"", warning.getMessageBody());
                assertEquals("42", warning.m_mdc.get("count"));
                assertEquals(second, warning.getOriginalMessage());
                assertNull(events.poll(5, SECONDS).getProperty("SERVICE"));
            } finally {
                input.shutdown();
            }
        }
    }

    @Test
    public void showsTheUserServiceInsteadOfItsSystemManager() {
        var parser = new TextLogParser("fixture");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        parser.accept(
                """
                {"__REALTIME_TIMESTAMP":"1700000000123456","MESSAGE":"ok","_SYSTEMD_UNIT":"user@1000.service","_SYSTEMD_USER_UNIT":"orders.service"}""",
                events);
        assertEquals("orders.service", events.getFirst().getProperty("SERVICE"));
    }

    @Test
    public void distinguishesIdenticalEventsWithoutExposingConnectionDetails() throws Exception {
        String line = "10:00:00 [main] INFO app.core - started\n";
        Path one = folder.newFolder("private").toPath().resolve("app.log");
        Path two = folder.newFolder("other").toPath().resolve("app.log");
        Files.writeString(one, line);
        Files.writeString(two, line);
        BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
        java.util.Set<String> sources = new java.util.HashSet<>();
        for (TextLogSource input : List.of(
                new TextLogSource(one, false, status::add),
                new TextLogSource(two, false, status::add),
                testCommand("SSH secret@demo", one.toString()),
                testCommand("SSH secret@demo", one.toString()))) {
            input.addChainsawEventBatchListener(batch -> events.addAll(batch));
            start(input);
            ChainsawLoggingEvent event = events.poll(5, SECONDS);
            assertNotNull(event);
            assertEquals("app.core", event.m_logger);
            String source = event.getProperty("SOURCE");
            assertNotNull(source);
            assertTrue(source.startsWith(input.getName().startsWith("SSH ") ? "SSH demo #" : "app.log #"));
            assertTrue(sources.add(source));
            assertTrue(ExpressionRule.getRule("PROP.SOURCE == '" + source + "'").evaluate(event, null));
            input.shutdown();
        }
    }

    @Test
    public void snapshotIncludesEmptyAndUnterminatedLines() throws Exception {
        Path file = folder.newFile("example.log").toPath();
        Files.writeString(file, "first\r\n\r\nlast");
        start(new TextLogSource(file, false, status::add));
        assertEquals("Finished reading example.log", status.poll(5, SECONDS));
        assertEquals(List.of("first", "", "last"), List.copyOf(rows));
        assertFalse(session.isRunning());
    }

    @Test
    public void followDetectsRegrowth() throws Exception {
        rewriteDuringDelivery("new\nnext\n");
        assertEquals("next", rows.poll(5, SECONDS));
    }

    @Test
    public void followDetectsEqualSizeReplacement() throws Exception {
        rewriteDuringDelivery("new\n");
    }

    private void rewriteDuringDelivery(String replacement) throws Exception {
        Path file = folder.newFile("rewrite.log").toPath();
        Files.writeString(file, "old\n");
        var follow = new TextLogSource(file, true, status::add);
        // Delivery blocks the reader, so truncation and regrowth happen between polls.
        follow.addChainsawEventBatchListener(batch -> {
            if ("old".equals(batch.getFirst().m_message)) {
                try {
                    Files.writeString(file, replacement);
                    Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1000));
                } catch (java.io.IOException ex) {
                    throw new java.io.UncheckedIOException(ex);
                }
            }
        });
        start(follow);
        assertEquals("old", rows.poll(5, SECONDS));
        assertEquals("new", rows.poll(3, SECONDS));
    }

    @Test
    public void followWaitsForANewlineAndDiscardsOldFragmentsAcrossRotation() throws Exception {
        Path file = folder.newFile("partial.log").toPath();
        Files.writeString(file, "first\nunfinished");
        start(new TextLogSource(file, true, status::add));
        assertEquals("first", rows.poll(5, SECONDS));
        assertNull(rows.poll(750, java.util.concurrent.TimeUnit.MILLISECONDS));
        Files.move(file, file.resolveSibling("partial.log.1"));
        assertNull(rows.poll(750, java.util.concurrent.TimeUnit.MILLISECONDS));
        Files.writeString(file, "replacement\n");
        assertEquals("replacement", rows.poll(5, SECONDS));
    }

    @Test
    public void followKeepsLateCauseAfterPublishingAnIdleEvent() throws Exception {
        Path file = folder.newFile("late.log").toPath();
        Files.writeString(file, "ERROR app - failed\n");
        start(new TextLogSource(file, true, status::add));
        assertEquals("ERROR app - failed", rows.poll(5, SECONDS));
        Files.writeString(file, "Caused by: java.lang.Exception: late\n", APPEND);
        assertEquals("Caused by: java.lang.Exception: late", rows.poll(5, SECONDS));
    }

    @Test
    public void followPreservesPartialUtf8AndFollowsThePath() throws Exception {
        Path file = folder.newFile("app.log").toPath();
        Files.writeString(file, "first\npart ");
        Files.write(file, new byte[] {(byte) 0xc3}, APPEND);
        BlockingQueue<String> labels = new LinkedBlockingQueue<>();
        TextLogSource follow = new TextLogSource(file, true, status::add);
        follow.addChainsawEventBatchListener(batch -> batch.forEach(event -> labels.add(event.getProperty("SOURCE"))));
        start(follow);
        assertEquals("first", rows.poll(5, SECONDS));
        Files.write(file, new byte[] {(byte) 0xa9, '\r', '\n'}, APPEND);
        assertEquals("part é", rows.poll(5, SECONDS));
        Files.writeString(file, "new\n");
        assertEquals("new", rows.poll(5, SECONDS));
        Files.move(file, file.resolveSibling("app.log.1"));
        Files.writeString(file, "after rotation\n");
        assertEquals("after rotation", rows.poll(5, SECONDS));
        assertEquals(4, labels.size());
        assertEquals(1, labels.stream().distinct().count());
        session.shutdown();
        assertFalse(session.isRunning());
        assertTrue(rows.isEmpty());
    }

    @Test
    public void recognisesLevelAndLoggerWithoutLosingTheOriginalLine() throws Exception {
        Path file = folder.newFile("example.log").toPath();
        Files.writeString(file, "INFO app.core - started\nWARN app.core - late\nERROR app.db - failed\nplain text\n");
        BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
        TextLogSource source = new TextLogSource(file, false, status::add);
        source.addChainsawEventBatchListener(events::addAll);
        start(source);
        assertEquals("Finished reading example.log", status.poll(5, SECONDS));
        assertEquals(4, events.size());
        assertEquals(
                2,
                events.stream()
                        .filter(e -> ExpressionRule.getRule("LEVEL >= WARN").evaluate(e, null))
                        .count());
        ChainsawLoggingEvent error = List.copyOf(events).get(2);
        assertEquals(Level.ERROR, error.m_level);
        assertEquals("app.db", error.m_logger);
        assertEquals("ERROR app.db - failed", error.m_message);
    }

    @Test
    public void missingFileReportsAnError() throws Exception {
        Path file = folder.getRoot().toPath().resolve("missing.log");
        start(new TextLogSource(file, false, status::add));
        assertTrue(status.poll(5, SECONDS).startsWith("Cannot read missing.log"));
        assertTrue(rows.isEmpty());
    }

    @Test
    public void sshPassesOneRemoteCommandAndRequiresAKnownHost() {
        String command = "journalctl -fu 'my service' | grep -i warning";
        List<String> args = TextLogSource.sshCommand("dev@work-host", command).command();
        assertEquals("ssh", args.get(0));
        assertTrue(args.contains("BatchMode=yes"));
        assertTrue(args.contains("ServerAliveInterval=30"));
        assertTrue(args.contains("ServerAliveCountMax=3"));
        assertTrue(args.contains("StrictHostKeyChecking=yes"));
        assertEquals(List.of("--", "dev@work-host", command), args.subList(args.size() - 3, args.size()));
        assertThrows(IllegalArgumentException.class, () -> TextLogSource.sshCommand("-V", command));
        assertThrows(IllegalArgumentException.class, () -> TextLogSource.sshCommand("a b", command));
        assertThrows(IllegalArgumentException.class, () -> TextLogSource.sshCommand("dev", " "));
    }

    @Test
    public void explicitIdentityIsOneLocalArgument() {
        Path identity = Path.of("keys", "my key").toAbsolutePath();
        List<String> args =
                TextLogSource.sshCommand("dev", "journalctl -f", identity).command();
        assertTrue(args.contains("IdentitiesOnly=yes"));
        assertEquals(identity.toString(), args.get(args.indexOf("-i") + 1));
        assertEquals(List.of("--", "dev", "journalctl -f"), args.subList(args.size() - 3, args.size()));
        assertFalse(TextLogSource.sshCommand("dev", "date").command().contains("-i"));
    }

    @Test
    public void commandReportsFailureAfterDeliveringItsOutput() throws Exception {
        start(testCommand("fail"));
        assertTrue(status.poll(5, SECONDS).contains("status 7"));
        assertEquals("SSH failed", session.getStreamStatus());
        assertEquals(List.of("first", "last"), List.copyOf(rows));
        assertFalse(session.isRunning());
    }

    @Test
    public void stopTerminatesACommandBlockedBetweenLines() throws Exception {
        start(testCommand("wait"));
        ProcessHandle child =
                ProcessHandle.of(Long.parseLong(rows.poll(5, SECONDS))).orElseThrow();
        assertEquals("SSH running", session.getStreamStatus());
        session.shutdown();
        assertEquals("SSH stopped", session.getStreamStatus());
        child.onExit().get(5, SECONDS);
        assertFalse(child.isAlive());
        assertFalse(session.isRunning());
        assertEquals("Stopped fixture", status.poll(5, SECONDS));
    }

    @Test
    public void identifiesJournalUnitsWithoutShowingOtherArguments() {
        TextLogSource source = TextLogSource.ssh(
                "test.example", "sudo -n journalctl -f -u checks.service -u audit.service TOKEN=private", status::add);
        assertEquals("SSH test.example · systemd journal · checks.service, audit.service", source.getSourceLabel());
        assertEquals(
                "SSH test.example",
                TextLogSource.ssh("test.example", "echo private", status::add).getSourceLabel());
    }

    @Test
    public void plainLinesHaveNoSyntheticLoggerHierarchy() throws Exception {
        Path path = folder.newFile("example.test.log").toPath();
        Files.writeString(path, "plain line\n");
        TextLogSource source = new TextLogSource(path, false, status::add);
        assertEquals(path.toAbsolutePath().toString(), source.getSourceLabel());
        BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
        source.addChainsawEventBatchListener(events::addAll);
        start(source);
        assertEquals("", events.poll(5, SECONDS).m_logger);
    }

    @Test
    public void journalRowsIdentifyTheUnitForFilesAndCommands() throws Exception {
        List<ChainsawLoggingEvent> events = snapshot("journal");
        assertEquals(6, events.size());
        assertEquals("audit.service", events.get(5).getProperty("SERVICE"));
        assertEquals("café\nok", events.get(5).m_message);
        assertEquals("checks.service", events.get(0).getProperty("SERVICE"));
        assertEquals("first\nsecond", events.get(0).m_message);
        assertEquals(Instant.ofEpochSecond(1700000000, 123456000), events.get(0).m_timestamp);
        assertEquals(Level.WARN, events.get(0).m_level);
        assertEquals("audit.service", events.get(1).getProperty("SERVICE"));
        assertNull(events.get(2).getProperty("SERVICE"));
        assertEquals("unknown", events.get(2).m_message);
        assertEquals(Files.readAllLines(sample("journal")).get(3), events.get(3).m_message);
        assertEquals(Files.readAllLines(sample("journal")).get(4), events.get(4).m_message);

        BlockingQueue<ChainsawLoggingEvent> streamed = new LinkedBlockingQueue<>();
        TextLogSource command = testCommand(sample("journal").toString());
        command.addChainsawEventBatchListener(streamed::addAll);
        start(command);
        assertEquals("checks.service", streamed.poll(5, SECONDS).getProperty("SERVICE"));
        assertEquals("audit.service", streamed.poll(5, SECONDS).getProperty("SERVICE"));
    }

    @Test
    public void appliesJsonPathsToFilesAndCommandStreams() throws Exception {
        Path input = sample("json-custom");
        var layout = JavaLayout.compile(
                JavaLayout.Dialect.JSON, "time=meta.at level=meta.severity logger=category message=text");
        for (var source : List.of(new TextLogSource(input, false, status::add), testCommand(input.toString()))) {
            try {
                source.setLayout(layout);
                start(source);
                assertEquals("save failed", rows.poll(5, SECONDS));
            } finally {
                source.shutdown();
            }
        }
    }

    @Test
    public void jsonSkipsUnrelatedFieldsButValidatesTheirContents() {
        String record =
                """
                {"timeMillis":1704067202000,"level":"INFO","loggerName":"orders","message":"paid","trace":true,"common":%s,"contextMap":{"level":"custom","trace":"ä"}}""";
        var parser = new TextLogParser("fixture");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        for (String value :
                List.of("[1,]", "[".repeat(64) + "]".repeat(64), "true false", "null,\"message\":\"other\"")) {
            String invalid = record.formatted(value);
            parser.accept(invalid, events);
            assertEquals(invalid, events.getLast().m_message);
        }
        parser.accept(record.formatted("[{\"message\":\"ignored\",\"nested\":[null,true,-1.2e3]}]"), events);
        assertEquals("paid", events.getLast().m_message);
        assertEquals("custom", events.getLast().m_mdc.get("level"));
        assertEquals("ä", events.getLast().m_mdc.get("trace"));
    }

    @Test
    public void invalidJournalBytesStillAllowResume() {
        var parser = new TextLogParser("fixture");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        for (String message : List.of("[256]", "[1.5]", "[-1]", "[false]", "[[42]]")) {
            parser.accept(
                    """
                    {"__REALTIME_TIMESTAMP":"1700000000123456","MESSAGE":%s,"__CURSOR":"s=a;i=6"}"""
                            .formatted(message),
                    events);
            assertEquals("s=a;i=6", parser.journalCursor);
            assertEquals("[Journal message unavailable]", events.getLast().m_message);
        }
    }

    @Test
    public void journalByteMessagesAndCursorsSurviveUnknownFields() {
        var parser = new TextLogParser("fixture");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        parser.accept(
                """
                {"__REALTIME_TIMESTAMP":"1700000000123456","PRIORITY":3,"MESSAGE":[195,188],"__CURSOR":"s=a;i=5","extra":{"__CURSOR":"wrong"}}""",
                events);
        assertEquals("ü", events.getFirst().m_message);
        assertEquals(Level.ERROR, events.getFirst().m_level);
        assertEquals("s=a;i=5", parser.journalCursor);
        assertEquals(Instant.parse("2023-11-14T22:13:20.123456Z"), events.getFirst().m_timestamp);
    }

    @Test
    public void malformedUtf8PreservesTheLineAndRecoversAtTheNextRecord() throws Exception {
        String valid = Files.readAllLines(sample("json-lines")).get(3);
        String damaged = "  " + valid;
        byte[] bytes = damaged.getBytes(StandardCharsets.UTF_8);
        bytes[damaged.indexOf("back")] = (byte) 0xff;
        Path file = folder.newFile("mixed.log").toPath();
        Files.writeString(file, "INFO app - previous\r\n");
        Files.write(file, bytes, APPEND);
        Files.writeString(file, "\r\n\t" + valid.replace("back", "café 😀"), APPEND);
        for (var input : List.of(new TextLogSource(file, false, status::add), testCommand(file.toString()))) {
            start(input);
            assertNotNull(status.poll(5, SECONDS));
            assertEquals("INFO app - previous", rows.poll());
            assertEquals(new String(bytes, StandardCharsets.UTF_8), rows.poll());
            assertEquals("café 😀", rows.poll());
            assertTrue(rows.isEmpty());
        }
    }

    @Test
    public void jsonLineLimitAppliesToContiguousAndSplitInput() throws Exception {
        String valid = Files.readAllLines(sample("json-lines")).get(3);
        String atLimit = " ".repeat(1024 * 1024 - valid.length()) + valid;
        Path file = folder.newFile("limit.log").toPath();
        for (boolean oversized : List.of(false, true)) {
            Files.writeString(file, atLimit + (oversized ? " " : "") + "\n");
            for (var input : List.of(new TextLogSource(file, false, status::add), testCommand(file.toString()))) {
                start(input);
                String result = status.poll(5, SECONDS);
                assertNotNull(result);
                if (oversized) {
                    assertTrue(result, result.contains("exceeds 1 MiB"));
                    assertTrue(rows.isEmpty());
                } else {
                    assertEquals("back", rows.poll());
                }
            }
        }
    }

    @Test
    public void jsonLines() throws Exception {
        assertJsonLines(snapshot("json-lines"));
        // The first UTF-8 byte of Ü ends the session's 8192-byte read buffer.
        String text = Files.readString(sample("json-lines"));
        Path padded = folder.newFile("split.log").toPath();
        Files.writeString(padded, " ".repeat(8191 - text.indexOf('Ü')) + text.stripTrailing());
        BlockingQueue<ChainsawLoggingEvent> streamed = new LinkedBlockingQueue<>();
        TextLogSource command = testCommand(padded.toString());
        command.addChainsawEventBatchListener(streamed::addAll);
        start(command);
        assertNotNull(status.poll(5, SECONDS));
        assertJsonLines(List.copyOf(streamed));
    }

    @Test
    public void malformedJsonStaysSeparateAndRecoveryStartsOnTheNextLine() throws Exception {
        String valid = Files.readAllLines(sample("json-lines")).get(3);
        for (String invalid : List.of(
                valid + " {}",
                valid.replace("INFO", "UNKNOWN"),
                valid.replace("1704067202000", "null"),
                valid.replace("back", "broken") + " garbage}")) {
            var parser = new TextLogParser("fixture");
            var parsed = new java.util.ArrayList<ChainsawLoggingEvent>();
            parser.accept("INFO app - previous", parsed);
            parser.accept("  " + invalid, parsed);
            parser.accept(valid, parsed);
            parser.finish(parsed);
            assertEquals(3, parsed.size());
            assertEquals("  " + invalid, parsed.get(1).m_message);
            assertEquals("back", parsed.get(2).m_message);
        }
    }

    private void assertJsonLines(List<ChainsawLoggingEvent> rows) throws Exception {
        assertEquals(5, rows.size());
        var first = rows.get(0);
        assertEquals("Über 😀\nfailed", first.m_message);
        assertEquals(Instant.parse("2024-01-01T00:00:00.123456789Z"), first.m_timestamp);
        assertEquals(Level.ERROR, first.m_level);
        assertEquals("orders.Store", first.m_logger);
        assertEquals("worker", first.m_threadName);
        assertEquals("42", first.m_mdc.get("order"));
        var ecs = rows.get(1);
        assertEquals("late", ecs.m_message);
        assertEquals(Instant.parse("2024-01-01T00:00:01.123Z"), ecs.m_timestamp);
        assertEquals(Level.WARN, ecs.m_level);
        assertEquals("orders.Api", ecs.m_logger);
        assertEquals("http", ecs.m_threadName);
        assertEquals("abc", ecs.m_mdc.get("trace.id"));
        assertEquals("orders", ecs.getProperty("SERVICE"));
        assertEquals(Files.readAllLines(sample("json-lines")).get(2), rows.get(2).m_message);
        assertEquals("back", rows.get(3).m_message);
        assertEquals(Instant.ofEpochMilli(1704067202000L), rows.get(3).m_timestamp);
        var nested = rows.get(4);
        assertEquals("orders.Db", nested.m_logger);
        assertEquals("pool", nested.m_threadName);
        assertEquals("billing", nested.getProperty("SERVICE"));
        assertEquals("def", nested.m_mdc.get("trace.id"));
        assertEquals("query failed\njava.lang.IllegalStateException: bad }\n\tat db.run(Db.java:1)", nested.m_message);
    }

    @Test
    public void selectedLayoutAppliesOnlyToOneFileOrCommand() throws Exception {
        Path path = sample("java-layout");
        var layout = JavaLayout.compile(
                JavaLayout.Dialect.LOG4J2, "%d{HH:mm:ss.SSS} [%thread] %-5level %logger | %X{request} - %msg%n");
        for (var input : List.of(new TextLogSource(path, false, status::add), testCommand(path.toString()))) {
            input.setLayout(layout);
            BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
            input.addChainsawEventBatchListener(events::addAll);
            start(input);
            assertNotNull(status.poll(5, SECONDS));
            assertEquals(3, events.size());
            assertEquals("abc", events.remove().m_mdc.get("request"));
            assertEquals("malformed", events.remove().m_message);
            assertEquals("orders.Api", events.remove().m_logger);
        }
    }

    @Test
    public void resetOnlyAffectsFutureLinesInTheSelectedFollowSession() throws Exception {
        Path path = folder.newFile("follow-layout.log").toPath();
        Files.writeString(path, "12:34:56.789 INFO|orders.Api|first\n");
        var input = new TextLogSource(path, true, status::add);
        input.setLayout(JavaLayout.compile(JavaLayout.Dialect.LOGBACK, "%d{HH:mm:ss.SSS} %p|%c|%m"));
        BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
        input.addChainsawEventBatchListener(events::addAll);
        start(input);
        var first = events.poll(5, SECONDS);
        assertEquals("orders.Api", first.m_logger);
        input.setLayout(null);
        Files.writeString(path, "INFO app.core - started\n", APPEND);
        assertEquals("app.core", events.poll(5, SECONDS).m_logger);
        assertEquals("first", first.getMessageBody());
    }

    @Test
    public void julRecords() throws Exception {
        // Generated with JDK 17 SimpleFormatter under en-US and de-DE.
        for (String locale : List.of("en-US", "de-DE")) {
            String name = "jul-" + locale;
            var file = snapshot(name);
            assertEquals(7, file.size());
            var levels =
                    List.of(Level.ERROR, Level.WARN, Level.INFO, Level.INFO, Level.DEBUG, Level.TRACE, Level.TRACE);
            var lines = Files.readAllLines(sample(name));
            var first = file.get(0);
            assertEquals("demo.Store", first.m_locationInfo.className);
            assertEquals("save", first.m_locationInfo.methodName);
            assertEquals(
                    LocalDateTime.of(2026, 12, 20, 14, 5, 6)
                            .atZone(ZoneId.systemDefault())
                            .toInstant(),
                    first.m_timestamp);
            assertEquals(String.join("\n", lines.subList(1, 4)), first.getMessageBody());

            var streamed = new LinkedBlockingQueue<ChainsawLoggingEvent>();
            var input = testCommand(sample(name).toString());
            input.addChainsawEventBatchListener(streamed::addAll);
            start(input);
            assertNotNull(status.poll(5, SECONDS));
            assertEquals(7, streamed.size());
            for (int i = 0; i < file.size(); i++) {
                var event = file.get(i);
                assertEquals(levels.get(i), event.m_level);
                String levelLine = lines.get(i == 0 ? 1 : 4 + 2 * i);
                String original = levelLine.substring(0, levelLine.indexOf(':'));
                assertEquals(original, event.getProperty("JUL_LEVEL"));
                var remote = streamed.remove();
                assertEquals(event.m_message, remote.m_message);
                assertEquals(event.m_timestamp, remote.m_timestamp);
                assertEquals(original, remote.getProperty("JUL_LEVEL"));
            }
        }
    }

    @Test
    public void julFallback() throws Exception {
        String header = "Jan 1, 2026 12:00:00 AM orders";
        var parser = new TextLogParser("No logger");
        var events = new java.util.ArrayList<ChainsawLoggingEvent>();
        var lines = List.of(header, "NOTICE: custom", "janv. 1, 2026 12:00:00 AM orders", "AVIS: autre");
        lines.forEach(line -> parser.accept(line, events));
        parser.accept(header, events);
        parser.accept("INFO: hello", events);
        parser.accept("", events);
        parser.accept(header, events);
        parser.finish(events);
        for (int i = 0; i < lines.size(); i++) assertEquals(lines.get(i), events.get(i).m_message);
        assertEquals("orders", events.get(4).m_logger);
        assertNull(events.get(4).m_locationInfo);
        assertEquals("", events.get(5).m_message);
        assertEquals(header, events.get(6).m_message);
    }

    @Test
    public void julAcrossCommandReads() throws Exception {
        String header = "Jan 1, 2026 12:00:00 AM orders\n";
        // Put the header and level on opposite sides of the command reader's 8192-byte boundary.
        Path path = folder.newFile("split-jul.log").toPath();
        Files.writeString(path, "x".repeat(8191 - header.length()) + "\n" + header + "WARNING: Über");
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        var input = testCommand(path.toString());
        input.addChainsawEventBatchListener(events::addAll);
        start(input);
        assertNotNull(status.poll(5, SECONDS));
        assertEquals(2, events.size());
        events.remove();
        assertEquals(Level.WARN, events.remove().m_level);
    }

    private Path sample(String name) throws Exception {
        return Path.of(getClass().getResource(name + ".log").toURI());
    }

    private List<ChainsawLoggingEvent> snapshot(String name) throws Exception {
        BlockingQueue<ChainsawLoggingEvent> events = new LinkedBlockingQueue<>();
        TextLogSource source = new TextLogSource(sample(name), false, status::add);
        source.addChainsawEventBatchListener(events::addAll);
        start(source);
        assertNotNull(status.poll(5, SECONDS));
        assertEquals("", source.getStreamStatus());
        return List.copyOf(events);
    }

    @Test
    public void springBootGroupsNestedExceptions() throws Exception {
        List<ChainsawLoggingEvent> events = snapshot("spring-boot");
        assertEquals(2, events.size());
        ChainsawLoggingEvent first = events.get(0);
        assertEquals(Level.ERROR, first.m_level);
        assertEquals("com.example.Payment", first.m_logger);
        assertEquals("http-1", first.m_threadName);
        assertEquals(Instant.parse("2026-12-15T13:32:02.456Z"), first.m_timestamp);
        assertEquals(String.join("\n", Files.readAllLines(sample("spring-boot")).subList(0, 7)), first.m_message);
        assertEquals(Level.INFO, events.get(1).m_level);
    }

    @Test
    public void detectsBothLog4jLayoutsAndFlushesAtEnd() throws Exception {
        List<ChainsawLoggingEvent> events = snapshot("log4j2");
        assertEquals(2, events.size());
        assertEquals("pool (worker) 1", events.get(0).m_threadName);
        assertEquals(Level.WARN, events.get(0).m_level);
        assertEquals(
                LocalDateTime.parse("2026-12-15T14:32:01.123")
                        .atZone(ZoneId.systemDefault())
                        .toInstant(),
                events.get(0).m_timestamp);
        assertEquals("http-1", events.get(1).m_threadName);
        assertTrue(events.get(1).m_message.endsWith("failed\n    order number 42"));
    }

    @Test
    public void detectsTimeOnlyLogback() throws Exception {
        List<ChainsawLoggingEvent> events = snapshot("logback");
        assertEquals(Level.DEBUG, events.get(0).m_level);
        assertEquals("main", events.get(0).m_threadName);
        assertEquals("com.example.Server", events.get(1).m_logger);
    }

    @Test
    public void unknownLinesStaySeparate() throws Exception {
        snapshot("plain");
        assertEquals(Files.readAllLines(sample("plain")), List.copyOf(rows));
    }

    @Test
    public void followsAnExceptionAcrossPolls() throws Exception {
        Path file = folder.newFile("follow.log").toPath();
        Files.writeString(file, "started\nERROR app - failed\n");
        start(new TextLogSource(file, true, status::add));
        assertEquals("started", rows.poll(5, SECONDS));
        Files.writeString(file, "java.lang.Exception: failure\n\tat app.Main.run(Main.java:1)\n", APPEND);
        assertEquals(Files.readString(file).substring(8).stripTrailing(), rows.poll(5, SECONDS));
        assertTrue(session.isRunning());
    }

    @Test
    public void commandGroupsSplitWritesBeforeProcessExit() throws Exception {
        start(testCommand("trace"));
        assertEquals(
                "ERROR app - failed\njava.lang.Exception: failure\n\tat app.Main.run(Main.java:1)",
                rows.poll(5, SECONDS));
        assertTrue(session.isRunning());
    }

    @Test
    public void commandAndFileProduceTheSameSpringBootEvents() throws Exception {
        List<ChainsawLoggingEvent> fileEvents = snapshot("spring-boot");
        BlockingQueue<ChainsawLoggingEvent> streamed = new LinkedBlockingQueue<>();
        TextLogSource command = testCommand(sample("spring-boot").toString());
        command.addChainsawEventBatchListener(streamed::addAll);
        start(command);
        assertEquals("Finished reading fixture", status.poll(5, SECONDS));
        assertEquals("SSH ended", command.getStreamStatus());
        assertEquals(fileEvents.size(), streamed.size());
        for (ChainsawLoggingEvent expected : fileEvents) {
            ChainsawLoggingEvent actual = streamed.remove();
            assertEquals(expected.m_timestamp, actual.m_timestamp);
            assertEquals(expected.m_level, actual.m_level);
            assertEquals(expected.m_threadName, actual.m_threadName);
            assertEquals(expected.m_logger, actual.m_logger);
            assertEquals(expected.m_message, actual.m_message);
        }
    }

    @Test
    public void fileBurstsUseBoundedBatchesAcrossReadBuffers() throws Exception {
        Path path = folder.newFile("burst.log").toPath();
        Files.writeString(path, ("x".repeat(8191) + "\n").repeat(600) + "last\n");
        TextLogSource source = new TextLogSource(path, true, status::add);
        BlockingQueue<Integer> sizes = new LinkedBlockingQueue<>();
        source.addChainsawEventBatchListener(events -> sizes.add(events.size()));
        start(source);
        for (int i = 0; i < 600; i++) {
            assertEquals(8191, rows.poll(5, SECONDS).length());
        }
        assertEquals("last", rows.poll(5, SECONDS));
        assertTrue("batches: " + sizes.size(), sizes.size() < 10);
        assertTrue(sizes.stream().allMatch(size -> size <= 256));
    }

    @Test
    public void omittedJournalMessageStillProvidesAResumePoint() {
        TextLogParser parser = new TextLogParser("No logger");
        List<ChainsawLoggingEvent> events = new java.util.ArrayList<>();
        parser.accept("{\"__CURSOR\":\"s=a;i=5\",\"__REALTIME_TIMESTAMP\":\"1000000\",\"MESSAGE\":null}", events);
        assertEquals("s=a;i=5", parser.journalCursor);
        assertEquals("[Journal message unavailable]", events.get(0).m_message);
    }

    @Test
    public void failedJournalCommandDoesNotRetry() throws Exception {
        start(journalFixture("denied"));
        assertTrue(status.poll(5, SECONDS).contains("connecting"));
        assertTrue(status.poll(5, SECONDS).contains("status 1"));
        assertFalse(session.isRunning());
    }

    @Test
    public void dockerResumesAfterLastCompleteLineOnDisconnect() throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(Fixture.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
        start(TextLogSource.dockerFollow(
                "fixture",
                since -> new ProcessBuilder(
                        java, "-cp", classes, Fixture.class.getName(), "docker", String.valueOf(since)),
                status::add));
        assertEquals("first", rows.poll(5, SECONDS));
        assertEquals("second", rows.poll(8, SECONDS));
        assertNull(rows.poll(1, SECONDS));
    }

    @Test
    public void journalResumesAfterDeliveredCursorAndDropsTornLine() throws Exception {
        BlockingQueue<String> labels = new LinkedBlockingQueue<>();
        TextLogSource journal = journalFixture();
        journal.addChainsawEventBatchListener(batch -> batch.forEach(event -> labels.add(event.getProperty("SOURCE"))));
        start(journal);
        assertEquals("first", rows.poll(5, SECONDS));
        assertEquals("second", rows.poll(8, SECONDS));
        assertTrue(session.getStreamStatus().contains("last received"));
        session.reconnect();
        assertEquals("third", rows.poll(5, SECONDS));
        assertEquals(3, labels.size());
        assertEquals(1, labels.stream().distinct().count());
        assertTrue(rows.isEmpty());
    }

    @Test
    public void stopCancelsJournalBackoff() throws Exception {
        start(journalFixture());
        assertEquals("first", rows.poll(5, SECONDS));
        for (int i = 0; i < 200 && !session.getStreamStatus().contains("retry 1"); i++) {
            Thread.sleep(10);
        }
        assertTrue(session.getStreamStatus().contains("retry 1"));
        session.shutdown();
        assertNull(rows.poll(1500, java.util.concurrent.TimeUnit.MILLISECONDS));
        assertFalse(session.isRunning());
    }

    @Test
    public void resumeCommandIsBoundedAndRejectsShellInput() {
        assertEquals(1, TextLogSource.retrySeconds(1));
        assertEquals(2, TextLogSource.retrySeconds(2));
        assertEquals(60, TextLogSource.retrySeconds(100));
        assertEquals(
                "journalctl -f --no-tail --after-cursor='s=a;i=2' -o json",
                TextLogSource.resumeCommand("journalctl -f -n 100 -o json", "s=a;i=2"));
        assertThrows(
                IllegalArgumentException.class,
                () -> TextLogSource.resumeCommand("journalctl -f -n 100 -o json", "a' ; id"));
    }

    private TextLogSource journalFixture() throws Exception {
        return journalFixture("journalctl -f -n 100 -o json");
    }

    private TextLogSource journalFixture(String command) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(Fixture.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
        return new TextLogSource(
                "fixture",
                new ProcessBuilder(java, "-cp", classes, Fixture.class.getName(), command),
                status::add,
                remote -> new ProcessBuilder(java, "-cp", classes, Fixture.class.getName(), remote));
    }

    private TextLogSource testCommand(String mode) throws Exception {
        return testCommand("fixture", mode);
    }

    private TextLogSource testCommand(String name, String mode) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(Fixture.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
        return new TextLogSource(
                name, new ProcessBuilder(java, "-cp", classes, Fixture.class.getName(), mode), status::add);
    }

    public static class Fixture {
        public static void main(String[] args) throws Exception {
            if ("docker".equals(args[0])) {
                String first = "2026-12-26T14:10:01.123456789Z";
                String second = "2026-12-26T14:10:02.123456789Z";
                if ("null".equals(args[1])) {
                    System.out.println(first + " first");
                    System.out.print(second + " sec");
                    System.exit(255);
                }
                if (first.equals(args[1])) System.out.println(first + " first");
                System.out.println(second + " second");
                Thread.sleep(30000);
            }
            if ("denied".equals(args[0])) {
                System.exit(1);
            }
            if (args[0].startsWith("journalctl")) {
                int id = args[0].contains("i=2'") ? 3 : args[0].contains("i=1'") ? 2 : 1;
                String message = new String[] {"", "first", "second", "third"}[id];
                System.out.println("{\"__CURSOR\":\"s=a;i=" + id
                        + "\",\"__REALTIME_TIMESTAMP\":\"1000000\",\"MESSAGE\":\"" + message + "\"}");
                if (id == 1) {
                    System.out.print("{partial");
                    System.exit(255);
                }
                Thread.sleep(30000);
            } else if ("trace".equals(args[0])) {
                System.out.println("ERROR app - failed");
                Thread.sleep(100);
                System.out.println("java.lang.Exception: failure\n\tat app.Main.run(Main.java:1)");
                Thread.sleep(10000);
            } else if ("wait".equals(args[0])) {
                System.out.println(ProcessHandle.current().pid());
                Thread.sleep(30000);
            } else if ("fail".equals(args[0])) {
                System.out.print("first\nlast");
                System.exit(7);
            } else {
                Files.copy(Path.of(args[0]), System.out);
            }
        }
    }
}

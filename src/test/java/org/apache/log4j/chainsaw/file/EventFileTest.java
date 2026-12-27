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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.xml.XMLDecoder;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class EventFileTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private ChainsawLoggingEvent event(String message) {
        return new ChainsawLoggingEventBuilder()
                .setTimestamp(Instant.parse("2026-12-16T12:34:56.123456789Z"))
                .setLogger("service<&>")
                .setThreadName("worker \"1\"")
                .setLevelFromString("ERROR")
                .setNDC("outer")
                .setMDC(Map.of("request", "a&b"))
                .setMessage(message)
                .create();
    }

    @Test
    public void preservesContextStackEmptyValuesAndOriginWithoutLeakingToNextEvent() throws Exception {
        var first = new ChainsawLoggingEventBuilder()
                .copyFromEvent(event("hello"))
                .setContextStack(List.of("a<&>", "", "001"))
                .setContextOrigin("Thread Context map")
                .setNDC("")
                .addMDCEntry("empty", "")
                .create();
        for (String name : List.of("context.xml", "context.zip")) {
            Path file = folder.newFile(name).toPath();
            EventFile.save(file, List.of(first, event("next")));
            var rows = new XMLDecoder().decode(file.toUri().toURL());
            assertEquals(first.contextStack, rows.getFirst().contextStack);
            assertEquals(first.contextOrigin, rows.getFirst().contextOrigin);
            assertEquals("", rows.getFirst().m_ndc);
            assertEquals("", rows.getFirst().m_mdc.get("empty"));
            assertTrue(rows.getLast().contextStack.isEmpty());
            assertEquals("MDC", rows.getLast().contextOrigin);
        }
    }

    @Test
    public void exportedReceiptTimeDoesNotBecomeARecordedTime() throws Exception {
        var input = new ChainsawLoggingEventBuilder()
                .copyFromEvent(event("untimed"))
                .setTimestamp(null)
                .create();
        Path file = folder.newFile("times.xml").toPath();
        EventFile.save(file, List.of(input, event("recorded")));
        var restored = new XMLDecoder().decode(file.toUri().toURL());
        assertEquals(ChainsawLoggingEvent.TimeOrigin.RECEIVED, restored.getFirst().timeOrigin);
        assertEquals(input.m_timestamp, restored.getFirst().m_timestamp);
        assertEquals(ChainsawLoggingEvent.TimeOrigin.RECORDED, restored.getLast().timeOrigin);
    }

    @Test
    public void preservesFieldsAndOrderInXmlAndZip() throws Exception {
        ChainsawLoggingEvent first = event("Über 😀 <tag> & ]]>\n\tat app.run()\nCaused by: timeout");
        first.setProperty("SOURCE", "app.log #123");
        first.setProperty("private", "ignore");
        for (String name : List.of("out.xml", "out.ZIP")) {
            Path file = folder.newFile(name).toPath();
            EventFile.save(file, List.of(first, event("second")));
            List<ChainsawLoggingEvent> rows =
                    new XMLDecoder().decode(file.toUri().toURL());
            assertEquals(2, rows.size());
            assertEquals("app.log #123", rows.get(0).getProperty("SOURCE"));
            assertNull(rows.get(0).getProperty("private"));
            assertNull(rows.get(1).getProperty("SOURCE"));
            ChainsawLoggingEvent actual = rows.get(0);
            assertEquals(first.m_timestamp, actual.m_timestamp);
            assertEquals(first.m_logger, actual.m_logger);
            assertEquals(first.m_level, actual.m_level);
            assertEquals(first.m_threadName, actual.m_threadName);
            assertEquals(first.m_message, actual.m_message);
            assertEquals(first.m_ndc, actual.m_ndc);
            assertEquals(first.m_mdc, actual.m_mdc);
            assertEquals("second", rows.get(1).m_message);
        }
    }

    @Test
    public void failedWritePreservesExistingDestinationAndRemovesTemporaryFile() throws Exception {
        Path file = folder.newFile("existing.xml").toPath();
        Files.writeString(file, "original");
        assertThrows(
                IOException.class,
                () -> EventFile.replace(file, out -> {
                    out.write(42);
                    throw new IOException("disk full");
                }));
        assertEquals("original", Files.readString(file));
        assertArrayEquals(new String[] {"existing.xml"}, folder.getRoot().list());
    }

    @Test
    public void rejectsMalformedDocumentsAndExternalEntities() throws Exception {
        Path file = folder.newFile("invalid.xml").toPath();
        for (String content : List.of(
                "<log4j:event>",
                "<log4j:event></log4j:event>",
                "<!DOCTYPE x [<!ENTITY ext SYSTEM 'file:///nonexistent'>]><log4j:event>&ext;</log4j:event>")) {
            Files.writeString(file, content);
            assertThrows(IOException.class, () -> new XMLDecoder()
                    .decode(file.toUri().toURL()));
        }
    }

    @Test
    public void readsCompleteExportFromStringAndPreservesCarriageReturns() throws Exception {
        Path file = folder.newFile("events.xml").toPath();
        String message = "first\r\nsecond";
        EventFile.save(file, List.of(event(message)));
        assertEquals(
                message, new XMLDecoder().decodeEvents(Files.readString(file)).firstElement().m_message);
    }

    @Test
    public void rejectsArchivesWithExtraEntriesAndOversizedXml() throws Exception {
        Path file = folder.newFile("snapshot.zip").toPath();
        Path source = folder.newFile("source.xml").toPath();
        EventFile.save(source, List.of(event("valid")));
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("first.xml"));
            Files.copy(source, zip);
            zip.putNextEntry(new ZipEntry("second.xml"));
            Files.copy(source, zip);
        }
        assertThrows(
                IOException.class, () -> new XMLDecoder().decode(file.toUri().toURL()));
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("big.xml"));
            byte[] block = new byte[65536];
            for (int i = 0; i < 257; i++) {
                zip.write(block);
            }
        }
        IOException error = assertThrows(
                IOException.class, () -> new XMLDecoder().decode(file.toUri().toURL()));
        assertTrue(error.getMessage().contains("16 MiB"));
    }

    @Test
    public void readsLegacyThrowableWithNestedCause() {
        String xml = "<?xml version='1.0'?><log4j:event timestamp='1' logger='app' thread='main' level='ERROR'>"
                + "<log4j:message>failed</log4j:message><log4j:throwable>Exception\nCaused by: timeout</log4j:throwable>"
                + "</log4j:event>";
        assertEquals("failed\nException\nCaused by: timeout", new XMLDecoder().decode(xml).m_message);
    }
}

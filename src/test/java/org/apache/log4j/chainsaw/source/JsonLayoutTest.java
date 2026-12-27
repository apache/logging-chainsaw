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

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.Level;
import org.junit.Test;

public class JsonLayoutTest {
    private List<String> samples() throws Exception {
        return Files.readAllLines(
                Path.of(getClass().getResource("json-layouts.log").toURI()));
    }

    @Test
    public void readsSameExceptionFromLog4jTemplateAndEcs() throws Exception {
        var parser = new TextLogParser("fixture");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        for (String line : samples()) parser.accept(line, rows);
        // Log4j 2.25.3 JsonLayout, stacktraceAsString, JsonTemplateLayout JsonLayout.json and EcsLayout.json.
        assertEquals(4, rows.size());
        for (var event : rows) {
            assertEquals(
                    "save failed\njava.lang.IllegalStateException: offline\n\tat orders.Store.save(Store.java:42)",
                    event.m_message.stripTrailing().replace(" ~[?:?]", ""));
            assertEquals("orders.Store", event.m_logger);
            assertEquals("worker", event.m_threadName);
            assertEquals(Level.ERROR, event.m_level);
            assertEquals("abc", event.m_mdc.get("trace.id"));
        }
        assertEquals(Instant.parse("2024-01-01T00:00:00.123456789Z"), rows.getFirst().m_timestamp);
        assertEquals(rows.getFirst().m_timestamp, rows.get(2).m_timestamp);
        assertEquals(Instant.parse("2024-01-01T00:00:00.123Z"), rows.getLast().m_timestamp);
    }

    @Test
    public void preservesOriginalUtf8AndReportsItsSize() throws Exception {
        var parser = new TextLogParser("fixture");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        String original = "  " + samples().getFirst().replace("endOfBatch", "Über");
        byte[] line = original.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        parser.accept(line, 0, line.length, rows);
        java.util.Arrays.fill(line, (byte) 0);
        var event = rows.getFirst();
        assertEquals(original, event.getOriginalMessage());
        assertEquals(line.length, event.originalJsonBytes());
        assertEquals(
                original,
                new org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder()
                        .copyFromEvent(event)
                        .create()
                        .getOriginalMessage());
    }

    @Test
    public void mapsRenamedKeysAndKeepsInvalidLinesSeparate() throws Exception {
        var layout = JavaLayout.compile(
                JavaLayout.Dialect.JSON,
                "time=meta.at level=meta.severity logger=category message=text thread=worker context=tags exception=failure");
        String line = Files.readString(
                        Path.of(getClass().getResource("json-custom.log").toURI()))
                .strip();
        var rows = new ArrayList<ChainsawLoggingEvent>();
        var parser = new TextLogParser("fixture", layout);
        for (String invalid : List.of(
                "[" + line + "]",
                line.substring(0, line.length() - 1),
                line.replace("severity", "other"),
                line.replace("meta", "missing"))) {
            assertNull(layout.preview(invalid));
            parser.accept(invalid, rows);
            assertEquals(invalid, rows.getLast().m_message);
        }
        byte[] bytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        parser.accept(bytes, 0, bytes.length, rows);
        assertEquals(5, rows.size());
        var event = rows.getLast();
        assertEquals(line, event.getOriginalMessage());
        assertEquals("orders.Store", event.m_logger);
        assertEquals(Level.ERROR, event.m_level);
        assertEquals("worker", event.m_threadName);
        assertEquals("abc", event.m_mdc.get("trace.id"));
        assertTrue(event.m_message.contains("Caused by: java.io.IOException"));
        assertEquals(Instant.parse("2024-01-01T00:00:00.123456789Z"), event.m_timestamp);
        assertTrue(layout.preview(line).contains("save failed"));
    }
}

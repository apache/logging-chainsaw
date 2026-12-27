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
import java.util.ArrayList;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.Level;
import org.junit.Test;

public class JavaLayoutTest {
    private static final String PATTERN = "%d{HH:mm:ss.SSS} [%thread] %-5level %logger | %X{request} - %msg%n";

    private Path sample() throws Exception {
        return Path.of(getClass().getResource("java-layout.log").toURI());
    }

    @Test
    public void readsBothBackendSamplesAndPreservesMismatches() throws Exception {
        // Log4j 2.25.3 and Logback 1.4.5 generated the same header.
        for (JavaLayout.Dialect dialect : java.util.List.of(JavaLayout.Dialect.LOG4J2, JavaLayout.Dialect.LOGBACK)) {
            String pattern = dialect == JavaLayout.Dialect.LOGBACK ? PATTERN.replace("%X", "%mdc") : PATTERN;
            var parser = new TextLogParser("fallback", JavaLayout.compile(dialect, pattern));
            var events = new ArrayList<ChainsawLoggingEvent>();
            for (String line : Files.readAllLines(sample())) parser.accept(line, events);
            parser.finish(events);
            assertEquals(3, events.size());
            var first = events.get(0);
            assertEquals("pool [io] 1", first.m_threadName);
            assertEquals("orders.Store", first.m_logger);
            assertEquals(Level.INFO, first.m_level);
            assertEquals("abc", first.m_mdc.get("request"));
            assertEquals(789000000, first.m_timestamp.getNano());
            assertEquals(
                    "Über 😀\njava.lang.IllegalStateException: failure\n\tat orders.Store.save(Store.java:42)",
                    first.getMessageBody());
            assertEquals("malformed", events.get(1).m_message);
            assertEquals("retry", events.get(2).getMessageBody());
        }
    }

    @Test
    public void previewShowsOnlyMatchedFieldsAndRejectsAmbiguousPatterns() throws Exception {
        JavaLayout layout = JavaLayout.compile(JavaLayout.Dialect.LOG4J2, PATTERN);
        String preview = layout.preview(Files.readAllLines(sample()).get(0));
        assertTrue(preview.contains("12:34:56.789"));
        assertTrue(preview.contains("request=abc"));
        assertTrue(preview.contains("Über 😀"));
        assertNull(layout.preview("not a header"));
        assertNull(layout.preview("25:10:30.000 [main] INFO  orders.Api | xyz - test"));
        for (String invalid : new String[] {"%logger%msg", "%logger{12}", "%unknown", "%mdc{key}"}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> JavaLayout.compile(JavaLayout.Dialect.LOG4J2, PATTERN.replace("%logger", invalid)));
        }
        var simple = JavaLayout.compile(JavaLayout.Dialect.LOGBACK, "%d{yyyy-MM-dd HH:mm:ss.SSS} %p %c - %m%n");
        assertTrue(simple.preview("2026-12-20 23:00:00.001 WARN app - example").contains("app"));
    }

    @Test
    public void parsesLiteralPercentAndRejectsAnEmptyLogger() {
        var layout = JavaLayout.compile(JavaLayout.Dialect.LOG4J2, "100%% %d{HH:mm:ss} %5p %c - %m%n");
        assertNotNull(layout.preview("100% 12:00:00  INFO app - done"));
        assertNull(layout.preview("100% 12:00:00  INFO  - no logger"));
        assertNull(layout.preview("100% 12:00:00 INFO! app - invalid padding"));
    }

    @Test
    public void preservesNestedCamelThreadsWhenUsingAPastedLayout() {
        var layout = JavaLayout.compile(JavaLayout.Dialect.LOG4J2, "%d{HH:mm:ss} (%thread) %level %logger - %msg");
        var parser = new TextLogParser("source", layout);
        var events = new ArrayList<ChainsawLoggingEvent>();
        parser.accept("12:00:00 (Camel (camel-1) INFO fake - task) ERROR real - (ok) WARN other - done", events);
        parser.accept("12:00:01 (main) WARN next - retry", events);
        parser.finish(events);
        assertEquals(2, events.size());
        assertEquals("Camel (camel-1) INFO fake - task", events.get(0).m_threadName);
        assertEquals("real", events.get(0).m_logger);
        assertEquals("(ok) WARN other - done", events.get(0).getMessageBody());
        assertEquals("retry", events.get(1).getMessageBody());
    }
}

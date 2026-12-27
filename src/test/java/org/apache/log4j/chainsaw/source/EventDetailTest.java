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

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import org.apache.log4j.chainsaw.layout.DefaultLayoutFactory;
import org.apache.log4j.chainsaw.layout.EventDetailLayout;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.junit.Test;

public class EventDetailTest {
    private final EventDetailLayout layout = new EventDetailLayout();

    @Test
    public void showsFailureAndDeepestCauseBeforeFrames() throws Exception {
        var parser = new TextLogParser("orders.log");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        try (var reader = new BufferedReader(
                new InputStreamReader(getClass().getResourceAsStream("spring-boot.log"), StandardCharsets.UTF_8))) {
            reader.lines().forEach(line -> parser.accept(line, rows));
        }
        parser.finish(rows);
        var event = rows.get(0);
        event.setProperty("SERVICE", "orders");
        layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
        String html = layout.format(event);
        assertTrue(html.contains("Payment failed"));
        assertTrue(html.contains("orders"));
        assertTrue(html.contains("http-1"));
        assertTrue(html.contains("com.example.Payment"));
        assertTrue(html.contains("java.net.SocketTimeoutException: timeout"));
        assertFalse(html.contains("Payment.java:42"));
        assertFalse(html.contains("Suppressed:"));
        assertFalse(layout.format(rows.get(1)).contains("Cause"));
    }

    @Test
    public void copiesOnlyTheTraceIncludingSuppressedFramesAndNestedCauses() {
        var parser = new TextLogParser("source");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        String trace = "java.lang.IllegalStateException: failure\n\tat app.Run.main(Run.java:4)\n"
                + "\tSuppressed: java.io.IOException: cleanup\n\tCaused by: java.io.IOException: suppressed cause\n"
                + "Caused by: java.io.IOException: retry\nCaused by: java.net.SocketException: closed";
        parser.accept("ERROR app - send failed", rows);
        trace.lines().forEach(line -> parser.accept(line, rows));
        parser.accept("INFO app - ok", rows);
        parser.finish(rows);
        layout.setConversionPattern("${throwable}");
        assertEquals(trace, layout.format(rows.get(0)));
        assertEquals("", layout.format(rows.get(1)));
        layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
        String summary = layout.format(rows.get(0));
        assertTrue(summary.contains("java.net.SocketException: closed"));
        assertFalse(summary.contains("suppressed cause"));
        assertTrue(summary.contains("Root cause"));
        assertTrue(summary.indexOf("java.net.SocketException: closed")
                < summary.indexOf("java.lang.IllegalStateException: failure"));
    }

    @Test
    public void rendersUserPatternsOnceAndTreatsLogDataAsLiteralText() {
        var parser = new TextLogParser("source");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        parser.accept("INFO app - <b> & ${logger}", rows);
        parser.finish(rows);
        layout.setConversionPattern("<p>${message}</p>");
        assertEquals("<p>INFO app - &lt;b&gt; &amp; ${logger}</p>", layout.format(rows.get(0)));
    }
}

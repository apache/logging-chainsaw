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

import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent.TimeOrigin;
import org.junit.Test;

public class ContextTest {
    @Test
    public void keepsRequestIdsWhenTimeIsMissingAndMarksInferredTimes() {
        var parser = new TextLogParser("fixture");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        parser.accept(
                """
                {"loggerName":"orders","message":"lost time","level":"INFO","contextMap":{"requestId":"001"}}""",
                rows);
        parser.accept(
                """
                {"log.logger":"api","message":"no clock","log.level":"INFO","trace.id":"abc"}""",
                rows);
        parser.accept(
                """
                {"@timestamp":"2026-01-01T10:00:00Z","log.logger":"api","message":"time","log.level":"INFO","trace.id":"abc"}""",
                rows);
        parser.accept("10:00:00 [main] INFO api - clock", rows);
        parser.finish(rows);
        assertEquals("001", rows.get(0).m_mdc.get("requestId"));
        assertEquals("abc", rows.get(1).m_mdc.get("trace.id"));
        assertEquals(TimeOrigin.RECEIVED, rows.get(0).timeOrigin);
        assertEquals(TimeOrigin.RECEIVED, rows.get(1).timeOrigin);
        assertEquals(TimeOrigin.RECORDED, rows.get(2).timeOrigin);
        assertEquals(TimeOrigin.LOCAL, rows.get(3).timeOrigin);
    }

    @Test
    public void keepsContextOnItsOwnRequestWhenAWorkerIsReused() {
        var parser = new TextLogParser("fixture");
        var rows = new ArrayList<ChainsawLoggingEvent>();
        String row =
                """
                {"thread":"worker","timeMillis":1,"level":"INFO","loggerName":"orders","message":"read"%s}""";
        parser.accept(
                row.formatted(
                        ",\"contextMap\":{\"id\":\"001-a/b\"},\"contextStack\":[\"outer\",\"\",\"inner\"],\"ndc\":\"trace\""),
                rows);
        parser.accept(row.formatted(",\"contextMap\":{\"id\":\"\"}"), rows);
        parser.accept(row.formatted(""), rows);
        assertEquals("001-a/b", rows.getFirst().m_mdc.get("id"));
        assertEquals("Thread Context map", rows.getFirst().contextOrigin);
        assertEquals(List.of("outer", "", "inner"), rows.getFirst().contextStack);
        assertEquals("trace", rows.getFirst().m_ndc);
        assertEquals("", rows.get(1).m_mdc.get("id"));
        assertNull(rows.getLast().m_mdc);
        assertNull(rows.getLast().m_ndc);
        assertTrue(rows.getLast().contextStack.isEmpty());
    }
}

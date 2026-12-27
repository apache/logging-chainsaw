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
package org.apache.log4j.chainsaw.logui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.rule.ExpressionRule;
import org.junit.Test;

public class ExpressionTabsTest {
    @Test
    public void clearingARequestDuringHistoryDoesNotDuplicateLiveEvents() throws Exception {
        var tabs = new ExpressionTabs();
        var rows = new ArrayList<ChainsawLoggingEvent>();
        var first = event("WARN");
        var second = event("INFO");
        var live = event("ERROR");
        org.apache.log4j.chainsaw.ChainsawEventBatchListener tab = rows::addAll;
        SwingUtilities.invokeAndWait(() -> {
            tabs.add(ExpressionRule.getRule("LEVEL >= WARN"), tab, List.of(first, second));
            tabs.showAll(tab, List.of(first, second));
            tabs.receiveChainsawEventBatch(List.of(live));
        });
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals(List.of(first, second, live), rows);
    }

    @Test
    public void exactContextAcrossSourcesTreatsPunctuationLiterally() throws Exception {
        var tabs = new ExpressionTabs();
        var rows = new ArrayList<ChainsawLoggingEvent>();
        var key = org.apache.log4j.chainsaw.logevents.ContextField.map("trace.id");
        String id = "001-a/b' && LEVEL > INFO";
        var builder = new ChainsawLoggingEventBuilder();
        var first = builder.addMDCEntry("trace.id", id).create();
        first.setProperty("SOURCE", "file");
        builder.clear();
        var second = builder.addMDCEntry("trace.id", id).create();
        second.setProperty("SOURCE", "ssh");
        var other = new ChainsawLoggingEventBuilder()
                .addMDCEntry("trace.id", id.toUpperCase(java.util.Locale.ROOT))
                .create();
        SwingUtilities.invokeAndWait(() -> {
            tabs.add(key.exact(id), rows::addAll, List.of(first, other));
            tabs.receiveChainsawEventBatch(List.of(other, event("INFO"), second));
        });
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals(List.of(first, second), rows);
    }

    @Test
    public void liveBatchesReachEachMatchingTabOnceInSourceOrder() {
        ExpressionTabs tabs = new ExpressionTabs();
        List<ChainsawLoggingEvent> warnings = new ArrayList<>();
        List<ChainsawLoggingEvent> errors = new ArrayList<>();
        tabs.add(ExpressionRule.getRule("LEVEL >= WARN"), warnings::addAll);
        tabs.add(ExpressionRule.getRule("LEVEL >= ERROR"), errors::addAll);

        ChainsawLoggingEvent warn = event("WARN");
        ChainsawLoggingEvent error = event("ERROR");
        tabs.receiveChainsawEventBatch(List.of(warn, event("INFO"), error));
        tabs.receiveChainsawEventBatch(List.of(event("INFO")));

        assertEquals(List.of(warn, error), warnings);
        assertEquals(List.of(error), errors);
    }

    @Test
    public void historyYieldsToSwingAndKeepsLiveMatchesInOrder() throws Exception {
        ExpressionTabs tabs = new ExpressionTabs();
        List<ChainsawLoggingEvent> history = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            history.add(event("WARN"));
        }
        List<ChainsawLoggingEvent> received = new ArrayList<>();
        ChainsawLoggingEvent live = event("ERROR");
        CountDownLatch complete = new CountDownLatch(1);
        AtomicInteger atInput = new AtomicInteger(-1);
        SwingUtilities.invokeAndWait(() -> {
            tabs.add(
                    ExpressionRule.getRule("LEVEL >= WARN"),
                    batch -> {
                        assertTrue(SwingUtilities.isEventDispatchThread());
                        received.addAll(batch);
                        if (batch.contains(live)) {
                            complete.countDown();
                        }
                    },
                    history);
            SwingUtilities.invokeLater(() -> {
                atInput.set(received.size());
                tabs.receiveChainsawEventBatch(List.of(event("INFO"), live));
            });
        });
        assertTrue(complete.await(5, TimeUnit.SECONDS));
        assertTrue(atInput.get() >= 0 && atInput.get() < history.size());
        List<ChainsawLoggingEvent> expected = new ArrayList<>(history);
        expected.add(live);
        assertEquals(expected, received);
    }

    private static ChainsawLoggingEvent event(String level) {
        return new ChainsawLoggingEventBuilder()
                .setLevelFromString(level)
                .setMessage(level)
                .create();
    }
}

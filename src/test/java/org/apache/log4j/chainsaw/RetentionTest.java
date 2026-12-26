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
package org.apache.log4j.chainsaw;

import static org.junit.Assert.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.color.RuleColorizer;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent.TimeOrigin;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.rule.ExpressionRule;
import org.junit.Test;

public class RetentionTest {
    @Test
    public void firstSnapshotBatchUsesTheRequestedRetentionImmediately() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int i = 0; i < 10; i++) {
                var model = new ChainsawCyclicBufferTableModel(1, new RuleColorizer(), "snapshot");
                model.setCyclic(false);
                model.addRows(java.util.List.of(row("first", Level.INFO), row("second", Level.INFO)));
                assertEquals(2, model.size());
            }
        });
    }

    @Test
    public void rapidChangesFinishWithTheLastRequestedLimit() throws Exception {
        var model = new ChainsawCyclicBufferTableModel(2, new RuleColorizer(), "toggle");
        var finished = new LinkedBlockingQueue<Integer>();
        SwingUtilities.invokeAndWait(() -> {
            model.isAddRow(row("first", Level.INFO));
            model.addPropertyChangeListener("refilter", event -> {
                if (Boolean.FALSE.equals(event.getNewValue())) finished.add(model.size());
            });
            model.setCyclic(false);
        });
        assertEquals(Integer.valueOf(1), finished.poll(5, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            model.addRows(java.util.List.of(row("second", Level.INFO), row("third", Level.INFO)));
            assertEquals(3, model.size());
            model.setCyclic(true);
            model.setCyclic(false);
            model.setCyclic(true);
        });
        assertEquals(Integer.valueOf(2), finished.poll(5, TimeUnit.SECONDS));
        assertEquals("second", model.getRow(0).getLoggingEvent().m_message);
        assertEquals("third", model.getRow(1).getLoggingEvent().m_message);
    }

    @Test
    public void retentionChangeCapturesSelectionOnSwingBeforeReplacingRows() throws Exception {
        var model = new ChainsawCyclicBufferTableModel(2, new RuleColorizer(), "selection");
        var selected = row("selected", Level.INFO);
        var callbacks = new LinkedBlockingQueue<String>();
        SwingUtilities.invokeAndWait(() -> {
            model.isAddRow(selected);
            model.addPropertyChangeListener(
                    "refilter",
                    event -> callbacks.add(event.getNewValue() + " " + SwingUtilities.isEventDispatchThread() + " "
                            + model.getRowCount()));
            model.addTableModelListener(event -> callbacks.add("table " + SwingUtilities.isEventDispatchThread()));
            model.setCyclic(false);
        });
        assertEquals("true true 1", callbacks.poll(5, TimeUnit.SECONDS));
        assertEquals("table true", callbacks.poll(5, TimeUnit.SECONDS));
        assertEquals("false true 1", callbacks.poll(5, TimeUnit.SECONDS));
        assertSame(selected, model.getRow(0));
    }

    @Test
    public void requestTimelineMergesTiesAndLateArrivalsRepeatably() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean reverse : new boolean[] {true, false}) {
                var model = new ChainsawCyclicBufferTableModel(10, new RuleColorizer(), "request");
                model.enableTimeline();
                var api = timed("api", "start", 2);
                var orders = timed("orders", "accepted", 2);
                model.addRows(reverse ? java.util.List.of(orders, api) : java.util.List.of(api, orders));
                model.addRows(java.util.List.of(timed("payments", "unknown", 0), timed("orders", "packed", 2)));
                model.sort();
                model.isAddRow(timed("api", "late", 1));
                model.sort();
                assertEquals(
                        java.util.List.of("late", "start", "accepted", "packed", "unknown"),
                        model.getFilteredEvents().stream()
                                .map(row -> row.getLoggingEvent().m_message)
                                .toList());
                model.sortColumn(ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1, false);
                model.sortColumn(ChainsawColumns.INDEX_TIMESTAMP_COL_NAME - 1, true);
                assertEquals("accepted", model.getRow(2).getLoggingEvent().m_message);
                assertEquals("packed", model.getRow(3).getLoggingEvent().m_message);
                assertEquals(2, model.getRowIndex(new LoggingEventWrapper(orders)));
            }
        });
    }

    private static LoggingEventWrapper timed(String service, String message, int nanos) {
        var event = new ChainsawLoggingEventBuilder()
                .setTimestamp(Instant.EPOCH.plusNanos(nanos), nanos == 0 ? TimeOrigin.RECEIVED : TimeOrigin.RECORDED)
                .setLogger("app")
                .setLevel(Level.INFO)
                .setMessage(message)
                .create();
        event.setProperty("SERVICE", service);
        event.setProperty("SOURCE", service + " #1");
        return new LoggingEventWrapper(event);
    }

    @Test
    public void promotesContextWithoutOverwritingColumnsOrLosingEmptyValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new ChainsawCyclicBufferTableModel(8, new RuleColorizer(), "test");
            var field = org.apache.log4j.chainsaw.logevents.ContextField.map("MESSAGE");
            var first = row("actual", Level.INFO);
            model.isAddRow(first);
            int index = model.addContextColumn(field);
            assertEquals(index, model.addContextColumn(field));
            assertEquals("actual", model.getValueAt(0, ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1));
            assertEquals("(absent)", model.getValueAt(0, index));
            for (String id : java.util.List.of("002", "", "001")) {
                var event = new org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder()
                        .copyFromEvent(first.getLoggingEvent())
                        .addMDCEntry("MESSAGE", id)
                        .create();
                model.isAddRow(new LoggingEventWrapper(event));
                assertEquals(id.isEmpty() ? "(empty)" : id, model.getValueAt(model.getRowCount() - 1, index));
                assertEquals(id.isEmpty(), field.exact("").evaluate(event, null));
            }
            assertFalse(field.exact("").evaluate(first.getLoggingEvent(), null));
            model.sortColumn(index, true);
            assertEquals("001", model.getValueAt(2, index));
        });
    }

    @Test
    public void unmatchedArrivalsEvictOldMatchesFromBothViews() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean search : new boolean[] {false, true}) {
                RuleMediator mediator = new RuleMediator(search);
                if (search) mediator.setFindRule(ExpressionRule.getRule("LEVEL >= WARN"));
                else mediator.setFilterRule(ExpressionRule.getRule("LEVEL >= WARN"));
                var model = new ChainsawCyclicBufferTableModel(3, new RuleColorizer(), "test");
                model.setRuleMediator(mediator);
                var first = row("first", Level.WARN);
                model.isAddRow(first);
                for (int i = 0; i < 30; i++) model.isAddRow(row("ordinary", Level.INFO));
                assertEquals(3, model.size());
                assertEquals(0, model.getRowCount());
                assertFalse(first.isDisplayed());
                assertFalse(model.getFilteredEvents().contains(first));
            }
        });
    }

    @Test
    public void sortedViewDropsOldestSourceEventInsteadOfFirstVisibleRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new ChainsawCyclicBufferTableModel(3, new RuleColorizer(), "test");
            model.isAddRow(row("z", Level.WARN));
            var keep = row("a", Level.WARN);
            model.isAddRow(keep);
            model.isAddRow(row("b", Level.WARN));
            model.sortColumn(ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1, true);
            assertSame(keep, model.getRow(0));
            model.isAddRow(row("c", Level.WARN));
            model.sort();
            assertSame(keep, model.getRow(0));
            assertEquals("c", model.getRow(2).getLoggingEvent().m_message);
        });
    }

    @Test
    public void wrappedListReleasesRemovedSlotsAndUsesLogicalIndices() {
        CyclicBufferList list = new CyclicBufferList(3);
        for (int i = 0; i < 5; i++) list.add(i);
        assertEquals(3, list.remove(1));
        assertEquals(Arrays.asList(2, 4), list);
        assertFalse(Arrays.asList(list.ea).contains(3));
        assertEquals(2, list.set(0, 7));
        list.add(5);
        assertEquals(Arrays.asList(7, 4, 5), list);
        assertEquals(5, list.getLast());
    }

    @Test
    public void liveSearchMatchesBelongToTheirOwnTab() {
        var colors = new RuleColorizer();
        var first = new ChainsawCyclicBufferTableModel(3, colors, "first");
        var second = new ChainsawCyclicBufferTableModel(3, colors, "second");
        first.updateEventsWithFindRule(ExpressionRule.getRule("LEVEL >= WARN"));
        second.updateEventsWithFindRule(ExpressionRule.getRule("LEVEL >= ERROR"));
        first.isAddRow(row("first", Level.WARN));
        second.isAddRow(row("second", Level.WARN));
        assertTrue(first.getRow(0).isSearchMatch());
        assertFalse(second.getRow(0).isSearchMatch());
        first.updateEventsWithFindRule(null);
        assertFalse(first.getRow(0).isSearchMatch());
        assertTrue(first.getRow(0).getSearchMatches().isEmpty());
    }

    @Test
    public void rowsWithoutSearchHighlightsShareEmptyStorage() {
        var first = row("first", Level.INFO);
        var second = row("second", Level.INFO);
        assertSame(first.getSearchMatches(), second.getSearchMatches());
        first.evaluateSearchRule(ExpressionRule.getRule("MSG ~= 'first'"));
        assertFalse(first.getSearchMatches().isEmpty());
        first.evaluateSearchRule(null);
        assertSame(first.getSearchMatches(), second.getSearchMatches());
    }

    @Test
    public void bytePressureEvictsMultipleRowsBeforeTheRowLimit() {
        var model = new ChainsawCyclicBufferTableModel(100, new RuleColorizer(), "test", 4096L);
        for (int i = 0; i < 4; i++) model.isAddRow(row("x".repeat(250), Level.INFO));
        assertEquals(4, model.size());
        var large = row("界".repeat(1700), Level.INFO);
        assertTrue(model.isAddRow(large));
        assertEquals(1, model.size());
        assertSame(large, model.getRow(0));
        model.clearModel();
        for (int i = 0; i < 4; i++) model.isAddRow(row("x".repeat(250), Level.INFO));
        assertEquals(4, model.size());
    }

    @Test
    public void oversizedPropertiesDoNotDisplaceHistoryInEitherView() {
        var main = new ChainsawCyclicBufferTableModel(10, new RuleColorizer(), "main", 1024);
        var search = new ChainsawCyclicBufferTableModel(10, new RuleColorizer(), "search", 1024);
        var keep = row("keep", Level.INFO);
        main.isAddRow(keep);
        search.isAddRow(new LoggingEventWrapper(keep));
        var oversized = row("small", Level.INFO);
        oversized.setProperty("trace", "x".repeat(1024));
        assertFalse(main.isAddRow(oversized));
        assertFalse(search.isAddRow(new LoggingEventWrapper(oversized)));
        assertSame(keep, main.getRow(0));
        assertEquals(1, search.size());
        assertEquals(1, main.getOversizedCount());
        main.clearModel();
        assertEquals(0, main.getOversizedCount());
    }

    @Test
    public void sortedBatchesKeepOnlyLiveMatchesIncludingEqualKeys() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new ChainsawCyclicBufferTableModel(5, new RuleColorizer(), "test");
            var rules = new RuleMediator(false);
            rules.setFilterRule(ExpressionRule.getRule("LEVEL >= WARN"));
            model.setRuleMediator(rules);
            model.sortColumn(ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1, false);
            for (int i = 0; i < 30; i++) {
                var a = row("a", Level.WARN);
                var b = row("a", Level.WARN);
                var z = row("z", Level.WARN);
                model.addRows(Arrays.asList(
                        row("old", Level.WARN), a, row("hidden", Level.INFO), z, b, row("hidden", Level.INFO)));
                model.sort();
                assertEquals(5, model.size());
                assertEquals(3, model.getRowCount());
                assertSame(z, model.getRow(0));
                assertSame(a, model.getRow(1));
                assertSame(b, model.getRow(2));
            }
        });
    }

    @Test
    public void equalLevelsAndMissingPropertiesCompareAsTies() {
        var first = row("first", Level.INFO);
        var second = row("second", Level.INFO);
        for (boolean ascending : new boolean[] {true, false}) {
            assertEquals(
                    0,
                    new ColumnComparator("LEVEL", ChainsawColumns.INDEX_LEVEL_COL_NAME - 1, ascending)
                            .compare(first, second));
            var property = new ColumnComparator("service", 100, ascending);
            assertEquals(0, property.compare(first, second));
            first.setProperty("service", "audit");
            assertEquals(ascending ? 1 : -1, property.compare(first, second));
            first.removeProperty("service");
        }
    }

    @Test
    public void oversizedEventsSkipSearchAndHighlightWork() {
        var model = new ChainsawCyclicBufferTableModel(5, new RuleColorizer(), "test", 1024);
        model.updateEventsWithFindRule(ExpressionRule.getRule("LEVEL >= WARN"));
        var oversized = row("x".repeat(1024), Level.WARN);
        assertFalse(model.isAddRow(oversized));
        assertFalse(oversized.isSearchMatch());
        assertTrue(oversized.getSearchMatches().isEmpty());
    }

    @Test
    public void refiningKeepsTheActiveSort() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new ChainsawCyclicBufferTableModel(5, new RuleColorizer(), "test");
            var rules = new RuleMediator(false);
            model.setRuleMediator(rules);
            var first = row("a", Level.WARN);
            model.addRows(Arrays.asList(row("z", Level.WARN), first, row("hidden", Level.INFO)));
            model.sortColumn(ChainsawColumns.INDEX_MESSAGE_COL_NAME - 1, true);
            rules.setFilterRule(ExpressionRule.getRule("LEVEL >= WARN"));
            assertEquals(2, model.getRowCount());
            assertSame(first, model.getRow(0));
        });
    }

    private static LoggingEventWrapper row(String message, Level level) {
        return new LoggingEventWrapper(new ChainsawLoggingEventBuilder()
                .setTimestamp(Instant.now())
                .setLogger("test")
                .setLevel(level)
                .setMessage(message)
                .create());
    }
}

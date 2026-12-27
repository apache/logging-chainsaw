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

import java.awt.EventQueue;
import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.chainsaw.ChainsawEventBatchListener;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.rule.Rule;

/** Source panels forward accepted batches on the same Swing thread that takes the history snapshot. */
final class ExpressionTabs implements ChainsawEventBatchListener {
    private final List<Subscription> tabs = new ArrayList<>();

    void add(Rule rule, ChainsawEventBatchListener tab) {
        add(rule, tab, List.of());
    }

    void add(Rule rule, ChainsawEventBatchListener tab, List<ChainsawLoggingEvent> history) {
        Subscription subscription = new Subscription(rule, tab);
        tabs.add(subscription);
        if (!history.isEmpty()) {
            subscription.history = history;
            EventQueue.invokeLater(subscription::scan);
        }
    }

    void showAll(ChainsawEventBatchListener tab, List<ChainsawLoggingEvent> history) {
        remove(tab);
        add(null, tab, history);
    }

    void remove(ChainsawEventBatchListener tab) {
        tabs.removeIf(subscription -> {
            if (subscription.tab != tab) return false;
            subscription.cancelled = true;
            return true;
        });
    }

    private static final class Subscription implements ChainsawEventBatchListener {
        private final Rule rule;
        private final ChainsawEventBatchListener tab;
        private List<ChainsawLoggingEvent> history;
        private int index;
        private boolean cancelled;
        private final List<ChainsawLoggingEvent> pending = new ArrayList<>();
        private final List<ChainsawLoggingEvent> live = new ArrayList<>();

        Subscription(Rule rule, ChainsawEventBatchListener tab) {
            this.rule = rule;
            this.tab = tab;
        }

        // Keep rule evaluation on the event thread, but let input and paints run between slices.
        private void scan() {
            if (cancelled) return;
            long start = System.nanoTime();
            do {
                ChainsawLoggingEvent event = history.get(index++);
                if (rule == null || rule.evaluate(event, null)) {
                    pending.add(event);
                }
            } while (index < history.size() && pending.size() < 512 && System.nanoTime() - start < 6000000L);
            // Yield frequently without triggering a table refresh for every sparse match.
            if (!pending.isEmpty() && (pending.size() == 512 || index == history.size())) {
                tab.receiveChainsawEventBatch(List.copyOf(pending));
                pending.clear();
            }
            if (index < history.size()) {
                EventQueue.invokeLater(this::scan);
                return;
            }
            history = null;
            if (!live.isEmpty()) {
                tab.receiveChainsawEventBatch(List.copyOf(live));
                live.clear();
            }
        }

        @Override
        public void receiveChainsawEventBatch(List<ChainsawLoggingEvent> events) {
            List<ChainsawLoggingEvent> matches = history == null ? new ArrayList<>() : live;
            for (ChainsawLoggingEvent event : events) {
                if (rule == null || rule.evaluate(event, null)) {
                    matches.add(event);
                }
            }
            if (history == null && !matches.isEmpty()) {
                tab.receiveChainsawEventBatch(matches);
            }
        }
    }

    @Override
    public void receiveChainsawEventBatch(List<ChainsawLoggingEvent> events) {
        for (ChainsawEventBatchListener tab : tabs) {
            tab.receiveChainsawEventBatch(events);
        }
    }
}

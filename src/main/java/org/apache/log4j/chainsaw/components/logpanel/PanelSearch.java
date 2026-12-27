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
package org.apache.log4j.chainsaw.components.logpanel;

import java.awt.EventQueue;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.apache.log4j.chainsaw.LoggingEventWrapper;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.rule.AbstractRule;
import org.apache.log4j.rule.Rule;

/** Prepare both table rules on Swing in short slices. Only the latest request can publish. */
final class PanelSearch {
    private int generation;

    void cancel() {
        generation++;
    }

    void start(List<LoggingEventWrapper> rows, Query find, Query refine, Query activeFind, Runnable publish) {
        int request = ++generation;
        new Runnable() {
            private int index;
            private final Map<ChainsawLoggingEvent, Map> highlights =
                    find == null ? null : new IdentityHashMap<>(rows.size());
            private Map scratch = new HashMap();
            private final Map<ChainsawLoggingEvent, Map> visible =
                    refine == null || refine == find ? null : new IdentityHashMap<>(rows.size());

            @Override
            public void run() {
                if (request != generation) {
                    return;
                }
                long start = System.nanoTime();
                int limit = Math.min(index + 512, rows.size());
                while (index < limit) {
                    LoggingEventWrapper row = rows.get(index++);
                    ChainsawLoggingEvent event = row.getLoggingEvent();
                    if (find != null) {
                        if (find == activeFind) {
                            highlights.put(event, row.isSearchMatch() ? row.getSearchMatches() : null);
                        } else if (find.rule.evaluate(event, scratch)) {
                            highlights.put(event, scratch);
                            scratch = new HashMap();
                        } else {
                            highlights.put(event, null);
                            scratch.clear();
                        }
                    }
                    if (visible != null) {
                        visible.put(event, refine.rule.evaluate(event, null) ? Map.of() : null);
                    }
                    if (System.nanoTime() - start >= 6000000L) {
                        break;
                    }
                }
                if (index < rows.size()) {
                    EventQueue.invokeLater(this);
                    return;
                }
                if (find != null) find.results = highlights;
                if (visible != null) refine.results = visible;
                try {
                    publish.run();
                } finally {
                    if (find != null) find.results = null;
                    if (refine != null) refine.results = null;
                }
            }
        }.run();
    }

    /** The main and search tables share event identities. Never retain evicted rows after publication. */
    static final class Query extends AbstractRule {
        private static final long serialVersionUID = 1L;
        private final Rule rule;
        private transient Map<ChainsawLoggingEvent, Map> results;

        Query(Rule rule) {
            this.rule = rule;
        }

        @Override
        public boolean evaluate(ChainsawLoggingEvent event, Map matches) {
            if (results == null || !results.containsKey(event)) {
                return rule.evaluate(event, matches);
            }
            Map found = results.get(event);
            if (found != null && matches != null) {
                matches.putAll(found);
            }
            return found != null;
        }
    }
}

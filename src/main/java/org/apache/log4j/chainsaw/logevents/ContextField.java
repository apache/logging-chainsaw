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
package org.apache.log4j.chainsaw.logevents;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.log4j.rule.AbstractRule;
import org.apache.log4j.rule.Rule;

/** A context selector is independent of the source and never stores the selected event. */
public record ContextField(String key, int stackIndex) {
    public static ContextField map(String key) {
        return new ContextField(Objects.requireNonNull(key), -1);
    }

    public static List<ContextField> fields(ChainsawLoggingEvent event) {
        var result = new ArrayList<ContextField>();
        if (event.m_mdc != null) event.m_mdc.keySet().stream().sorted().forEach(k -> result.add(map(k)));
        for (int i = 0; i < event.contextStack.size(); i++) result.add(new ContextField(null, i));
        if (event.m_ndc != null) result.add(new ContextField(null, -1));
        return result;
    }

    public String origin(ChainsawLoggingEvent event) {
        return key != null ? event.contextOrigin : stackIndex >= 0 ? "Thread Context stack" : "NDC";
    }

    public String column() {
        return key != null ? "Context · " + key : stackIndex >= 0 ? "Stack [" + stackIndex + "]" : "Nested context";
    }

    public String value(ChainsawLoggingEvent event) {
        if (key != null) return event.m_mdc == null ? null : event.m_mdc.get(key);
        if (stackIndex < 0) return event.m_ndc;
        return stackIndex < event.contextStack.size() ? event.contextStack.get(stackIndex) : null;
    }

    public String display(ChainsawLoggingEvent event) {
        String value = value(event);
        return value == null ? "(absent)" : value.isEmpty() ? "(empty)" : value;
    }

    public Rule exact(String expected) {
        Objects.requireNonNull(expected);
        return new AbstractRule() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean evaluate(ChainsawLoggingEvent event, Map matches) {
                return expected.equals(value(event));
            }
        };
    }
}

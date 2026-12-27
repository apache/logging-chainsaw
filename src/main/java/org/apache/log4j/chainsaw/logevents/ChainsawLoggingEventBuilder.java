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

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 *
 */
public class ChainsawLoggingEventBuilder {

    // All fields are package-private so that ChainsawLoggingEvent can access
    ChainsawLoggingEvent.TimeOrigin timeOrigin = ChainsawLoggingEvent.TimeOrigin.RECORDED;
    Instant m_timestamp;
    Level m_level;
    String m_message;
    byte[] originalJson;

    public ChainsawLoggingEventBuilder setOriginalText(String text) {
        originalJson = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return this;
    }

    public ChainsawLoggingEventBuilder setOriginalJson(byte[] line) {
        originalJson = line.clone();
        return this;
    }

    int messageBodyOffset;
    String m_threadName;
    String m_logger;
    LocationInfo m_locationInfo;
    String m_ndc;
    String contextOrigin = "MDC";
    java.util.List<String> contextStack = java.util.List.of();

    public ChainsawLoggingEventBuilder setContextOrigin(String origin) {
        contextOrigin = origin;
        return this;
    }

    public ChainsawLoggingEventBuilder setContextStack(java.util.List<String> stack) {
        contextStack = java.util.List.copyOf(stack);
        return this;
    }

    Map<String, String> m_mdc;

    public ChainsawLoggingEventBuilder() {}

    /**
     * Copy fields from an already-existing log event.
     * Clears any data that already exists in this builder.
     */
    public ChainsawLoggingEventBuilder copyFromEvent(final ChainsawLoggingEvent evt) {
        clear();
        timeOrigin = evt.timeOrigin;
        m_timestamp = evt.m_timestamp;
        m_level = evt.m_level;
        m_message = evt.m_message;
        originalJson = evt.originalJson;
        messageBodyOffset = evt.messageBodyOffset;
        m_threadName = evt.m_threadName;
        m_logger = evt.m_logger;
        m_locationInfo = evt.m_locationInfo;
        m_ndc = evt.m_ndc;
        contextOrigin = evt.contextOrigin;
        contextStack = evt.contextStack;
        if (evt.m_mdc != null) {
            m_mdc = new HashMap<>(evt.m_mdc);
        }
        return this;
    }

    public void clear() {
        timeOrigin = ChainsawLoggingEvent.TimeOrigin.RECORDED;
        m_timestamp = null;
        m_level = null;
        m_message = null;
        originalJson = null;
        messageBodyOffset = 0;
        m_logger = null;
        m_locationInfo = null;
        m_ndc = null;
        contextOrigin = "MDC";
        contextStack = java.util.List.of();
        m_mdc = null;
    }

    public ChainsawLoggingEventBuilder setTimestamp(Instant inTimestamp) {
        return setTimestamp(inTimestamp, ChainsawLoggingEvent.TimeOrigin.RECORDED);
    }

    public ChainsawLoggingEventBuilder setTimestamp(Instant inTimestamp, ChainsawLoggingEvent.TimeOrigin origin) {
        timeOrigin = origin;
        m_timestamp = inTimestamp;
        return this;
    }

    public ChainsawLoggingEventBuilder setLevel(Level inLevel) {
        m_level = inLevel;
        return this;
    }

    public ChainsawLoggingEventBuilder setLevelFromString(String inLevel) {
        m_level = Level.valueOf(inLevel);
        return this;
    }

    public ChainsawLoggingEventBuilder setMessage(String inMessage) {
        return setMessage(inMessage, 0);
    }

    public ChainsawLoggingEventBuilder setMessage(String inMessage, int bodyOffset) {
        if (bodyOffset < 0 || bodyOffset > (inMessage == null ? 0 : inMessage.length())) {
            throw new IllegalArgumentException("Invalid message body offset");
        }
        originalJson = null;
        m_message = inMessage;
        messageBodyOffset = bodyOffset;
        return this;
    }

    public ChainsawLoggingEventBuilder setThreadName(String threadName) {
        m_threadName = threadName;
        return this;
    }

    public ChainsawLoggingEventBuilder setLogger(String logger) {
        m_logger = logger;
        return this;
    }

    public ChainsawLoggingEventBuilder setLocationInfo(LocationInfo info) {
        m_locationInfo = info;
        return this;
    }

    public ChainsawLoggingEventBuilder setNDC(String ndc) {
        m_ndc = ndc;
        return this;
    }

    public ChainsawLoggingEventBuilder setMDC(Map<String, String> mdc) {
        m_mdc = mdc;
        return this;
    }

    public ChainsawLoggingEventBuilder addMDCEntry(String key, String value) {
        if (m_mdc == null) {
            m_mdc = new HashMap<>();
        }
        m_mdc.put(key, value);
        return this;
    }

    public ChainsawLoggingEvent create() {
        return new ChainsawLoggingEvent(this);
    }
}

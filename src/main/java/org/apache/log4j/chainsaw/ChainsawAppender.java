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

import java.time.Instant;
import java.util.List;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.plugins.Plugin;
import org.apache.logging.log4j.core.config.plugins.PluginAttribute;
import org.apache.logging.log4j.core.config.plugins.PluginFactory;

@Plugin(name = "ChainsawAppender", category = "Core", elementType = "appender", printObject = true)
public final class ChainsawAppender extends AbstractAppender {

    private volatile ChainsawEventBatchListener listener;
    private volatile boolean paused;

    // Rendering a log row can itself produce log events. Only the Swing thread accesses this flag.
    private boolean delivering;

    private ChainsawAppender(String name) {
        super(name, null, null, true, Property.EMPTY_ARRAY);
    }

    @PluginFactory
    public static ChainsawAppender createAppender(@PluginAttribute("name") String name) {
        if (name == null) {
            LOGGER.error("No name provided for ChainsawAppender");
            return null;
        }

        return new ChainsawAppender(name);
    }

    @Override
    public void append(final LogEvent event) {
        ChainsawEventBatchListener target = listener;
        if (target == null || !isStarted() || paused || (SwingUtilities.isEventDispatchThread() && delivering)) {
            return;
        }
        ChainsawLoggingEventBuilder builder = new ChainsawLoggingEventBuilder();

        builder.setLevelFromString(event.getLevel().name())
                .setLogger(event.getLoggerName())
                .setMessage(event.getMessage().getFormattedMessage())
                .setThreadName(event.getThreadName())
                .setTimestamp(Instant.ofEpochMilli(event.getInstant().getEpochMillisecond()));

        var batch = List.of(builder.create());
        SwingUtilities.invokeLater(() -> {
            if (isStarted() && !paused && listener == target) {
                delivering = true;
                try {
                    target.receiveChainsawEventBatch(batch);
                } finally {
                    delivering = false;
                }
            }
        });
    }

    public void setBatchListener(ChainsawEventBatchListener listener) {
        this.listener = listener;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }
}

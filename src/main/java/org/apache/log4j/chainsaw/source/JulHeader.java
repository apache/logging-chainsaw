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

import java.text.ParsePosition;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent.TimeOrigin;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.Level;
import org.apache.log4j.chainsaw.logevents.LocationInfo;

/** A possible JDK SimpleFormatter first line, confirmed only by a following level. */
record JulHeader(String line, Instant timestamp, String origin) {
    private static final List<DateTimeFormatter> FORMATS = List.of(formatter(Locale.US), formatter(Locale.GERMANY));

    private static DateTimeFormatter formatter(Locale locale) {
        return DateTimeFormatter.ofPattern("MMM d, uuuu h:mm:ss a", locale).withResolverStyle(ResolverStyle.STRICT);
    }

    static JulHeader parse(String line) {
        if (line.length() < 22 || !Character.isUpperCase(line.charAt(0))) return null;
        int comma = line.indexOf(',');
        if (comma < 5 || comma > 9) return null;
        for (DateTimeFormatter format : FORMATS) {
            try {
                ParsePosition position = new ParsePosition(0);
                var parsed = format.parse(line, position);
                int end = position.getIndex();
                if (end + 1 >= line.length() || line.charAt(end) != ' ') continue;
                var time = LocalDateTime.from(parsed)
                        .atZone(ZoneId.systemDefault())
                        .toInstant();
                return new JulHeader(line, time, line.substring(end + 1));
            } catch (DateTimeException ignored) {
                // A different locale or plain text.
            }
        }
        return null;
    }

    ChainsawLoggingEventBuilder event(String label, String fallback) {
        Level level =
                switch (label) {
                    case "SEVERE", "SCHWERWIEGEND" -> Level.ERROR;
                    case "WARNING", "WARNUNG" -> Level.WARN;
                    case "INFO", "INFORMATION", "CONFIG", "KONFIGURATION" -> Level.INFO;
                    case "FINE", "FEIN" -> Level.DEBUG;
                    case "FINER", "FINEST", "FEINER", "AM FEINSTEN" -> Level.TRACE;
                    default -> null;
                };
        if (level == null) return null;
        var builder = new ChainsawLoggingEventBuilder()
                .setTimestamp(timestamp, TimeOrigin.LOCAL)
                .setLevel(level);
        int space = origin.indexOf(' ');
        if (space < 0) return builder.setLogger(origin);
        return builder.setLogger(fallback)
                .setLocationInfo(new LocationInfo("", origin.substring(0, space), origin.substring(space + 1), -1));
    }
}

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

import java.util.regex.Pattern;

/** Splits a Java exception from the message without modifying the original event. */
public final class JavaStackTrace {
    private static final Pattern CLASS_NAME = Pattern.compile("[\\w.$]++");
    public final String message;
    public final String original;
    public final String cause;
    public final String trace;

    private JavaStackTrace(String message, String original, String cause, String trace) {
        this.message = message;
        this.original = original;
        this.cause = cause;
        this.trace = trace;
    }

    public static JavaStackTrace parse(ChainsawLoggingEvent event) {
        String body = event.getMessageBody();
        if (body == null) {
            return new JavaStackTrace("", "", "", "");
        }
        int start = -1;
        String original = "";
        String cause = "";
        for (int i = 0; i < body.length(); ) {
            int end = body.indexOf('\n', i);
            if (end < 0) {
                end = body.length();
            }
            if (body.startsWith("Caused by:", i)) {
                if (start < 0) {
                    start = i;
                }
                cause = body.substring(i + "Caused by:".length(), end).strip();
            } else if (start < 0) {
                String line = body.substring(i, end).stripTrailing();
                if (isThrowable(line)) {
                    start = i;
                    original = line;
                    cause = line;
                } else if (line.stripLeading().startsWith("at ") && line.contains("(") && line.endsWith(")")) {
                    start = i;
                }
            }
            i = end + 1;
        }
        if (start < 0) {
            return new JavaStackTrace(body, "", "", "");
        }
        return new JavaStackTrace(
                start == 0 ? "" : body.substring(0, start - 1), original, cause, body.substring(start));
    }

    public static boolean isThrowable(String line) {
        if (line.startsWith("Exception in thread \"")) {
            return true;
        }
        int colon = line.indexOf(':');
        String type = colon < 0 ? line : line.substring(0, colon);
        return (type.endsWith("Exception") || type.endsWith("Error") || type.endsWith("Throwable"))
                && CLASS_NAME.matcher(type).matches();
    }
}

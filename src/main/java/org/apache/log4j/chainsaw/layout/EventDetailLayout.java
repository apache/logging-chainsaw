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
package org.apache.log4j.chainsaw.layout;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.JavaStackTrace;
import org.apache.logging.log4j.core.lookup.StrSubstitutor;

/**
 * This layout is used for formatting HTML text for use inside
 * the Chainsaw Event Detail Panel, and the tooltip used
 * when mouse-over on a particular log event row.
 * <p>
 * It relies an an internal PatternLayout to accomplish this, but ensures HTML characters
 * from any LoggingEvent are escaped first.
 *
 * @author Paul Smith &lt;psmith@apache.org&gt;
 */
public class EventDetailLayout {

    private String m_conversionPattern;
    private DateTimeFormatter m_dateFormat;

    public EventDetailLayout() {
        m_dateFormat = DateTimeFormatter.ISO_LOCAL_TIME;
    }

    public void setConversionPattern(String conversionPattern) {
        m_conversionPattern = conversionPattern;
    }

    public String getConversionPattern() {
        return m_conversionPattern;
    }

    public void setDateformat(DateTimeFormatter dateFormat) {
        m_dateFormat = dateFormat;
    }

    public DateTimeFormatter getDateformat() {
        return m_dateFormat;
    }

    //  /* (non-Javadoc)
    //   * @see org.apache.log4j.Layout#format(java.io.Writer, org.apache.log4j.spi.LoggingEvent)
    //   */
    //  public void format(Writer output, LoggingEvent event)
    //    throws IOException {
    //    boolean pastFirst = false;
    //    output.write("<html><body><table cellspacing=0 cellpadding=0>");
    //
    //    List columnNames = ChainsawColumns.getColumnsNames();
    //
    //    Vector v = ChainsawAppenderHandler.convert(event);
    //
    //    /**
    //     * we need to add the ID property from the event
    //     */
    //    v.add(event.getProperty(ChainsawConstants.LOG4J_ID_KEY));
    //
    //    //             ListIterator iter = displayFilter.getDetailColumns().listIterator();
    //    Iterator iter = columnNames.iterator();
    //    String column = null;
    //    int index = -1;
    //
    //    while (iter.hasNext()) {
    //      column = (String) iter.next();
    //      index = columnNames.indexOf(column);
    //
    //      if (index > -1) {
    //        if (pastFirst) {
    //          output.write("</td></tr>");
    //        }
    //
    //        output.write("<tr><td valign=\"top\"><b>");
    //        output.write(column);
    //        output.write(": </b></td><td>");
    //
    //
    //        if (index<v.size()) {
    //			Object o = v.get(index);
    //
    //			if (o != null) {
    //				output.write(escape(o.toString()));
    //			} else {
    //				output.write("{null}");
    //			}
    //
    //		}else {
    ////            output.write("Invalid column " + column + " (index=" + index + ")");
    //        }
    //
    //        pastFirst = true;
    //      }
    //    }
    //
    //    output.write("</table></body></html>");
    //  }

    /**
     * Escape &lt;, &gt; &amp; and &quot; as their entities. It is very
     * dumb about &amp; handling.
     *
     * @param aStr the String to escape.
     * @return the escaped String
     */
    private static String escape(String string) {
        if (string == null) {
            return "";
        }

        final StringBuilder buf = new StringBuilder();

        for (int i = 0; i < string.length(); i++) {
            char c = string.charAt(i);

            switch (c) {
                case '<':
                    buf.append("&lt;");

                    break;

                case '>':
                    buf.append("&gt;");

                    break;

                case '\"':
                    buf.append("&quot;");

                    break;

                case '&':
                    buf.append("&amp;");

                    break;

                default:
                    buf.append(c);

                    break;
            }
        }

        return buf.toString();
    }

    public boolean ignoresThrowable() {
        return false;
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.spi.OptionHandler#activateOptions()
     */
    public void activateOptions() {}

    /* (non-Javadoc)
     * @see org.apache.log4j.Layout#format(java.io.Writer, org.apache.log4j.spi.LoggingEvent)
     */
    public String format(final ChainsawLoggingEvent event) {
        return format(event, JavaStackTrace.parse(event));
    }

    public String format(ChainsawLoggingEvent event, JavaStackTrace parts) {
        Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("level", event.m_level.toString());
        valuesMap.put(
                "severityStyle",
                switch (event.m_level) {
                    case ERROR, FATAL -> "failure";
                    case WARN -> "warning";
                    default -> "muted";
                });
        valuesMap.put("logger", event.m_logger);
        valuesMap.put("time", event.m_timestamp.atZone(ZoneId.systemDefault()).format(m_dateFormat));
        valuesMap.put("millisdelta", event.getProperty(ChainsawConstants.MILLIS_DELTA_COL_NAME_LOWERCASE));
        valuesMap.put("thread", event.m_threadName);
        if (m_conversionPattern.contains("${message}")) {
            valuesMap.put("message", event.m_message);
        }
        valuesMap.put("marker", "");
        if (m_conversionPattern.contains("${throwable}")) {
            valuesMap.put("throwable", parts.trace);
        }
        if (m_conversionPattern.contains("${properties}")) {
            valuesMap.put("properties", event.getProperties().toString());
            valuesMap.put("ndc", event.m_ndc);
            var location = event.m_locationInfo;
            valuesMap.put("class", location == null ? "" : location.className);
            valuesMap.put("method", location == null ? "" : location.methodName);
            valuesMap.put("file", location == null ? "" : location.fileName);
            valuesMap.put("line", location == null ? "" : Integer.toString(location.lineNumber));
        }
        valuesMap.replaceAll((key, value) -> escape(value));
        String service = event.getProperty("SERVICE");
        valuesMap.put("service", service == null ? "" : escape(service) + " &nbsp;·&nbsp; ");
        if (m_conversionPattern.contains("${headline}")) {
            valuesMap.put("headline", escape(parts.message).replace("\n", "<br>"));
        }
        if (m_conversionPattern.contains("${summaryMessage}")) {
            valuesMap.put("summaryMessage", summaryMessage(parts.message));
        }
        if (m_conversionPattern.contains("${origin}")) {
            String logger = valuesMap.get("logger");
            String thread = valuesMap.get("thread");
            String origin = logger.isBlank() ? thread : thread.isBlank() ? logger : logger + " &nbsp;·&nbsp; " + thread;
            valuesMap.put(
                    "origin",
                    origin.isBlank() ? "" : "<div class=\"muted\" style=\"margin-top: 6px\">" + origin + "</div>");
        }
        String failure = parts.original.isEmpty() || parts.original.equals(parts.cause)
                ? ""
                : "<div style=\"margin-top: 6px\"><b>Outer exception</b> &nbsp;" + escape(parts.original) + "</div>";
        String cause = parts.cause.isEmpty()
                ? ""
                : "<div style=\"margin-top: 10px\"><span class=\"muted\">Root cause</span><br><b class=\"failure\">"
                        + escape(parts.cause) + "</b></div>";
        valuesMap.put("cause", cause + failure);
        return new StrSubstitutor(valuesMap).replace(m_conversionPattern);
    }

    private static String summaryMessage(String body) {
        if (body.isEmpty()) return "";
        String text = body.replace("\r\n", "\n").replace('\r', '\n');
        int firstBreak = text.indexOf('\n');
        String title = firstBreak < 0 ? text : text.substring(0, firstBreak);
        String headline = "<div style=\"margin-top: 10px; font-size: 120%\"><b>" + escape(title) + "</b></div>";
        if (firstBreak < 0) return headline;
        String rest =
                escape(text.substring(firstBreak + 1)).replace("\n", "<br>").replace("\t", "&nbsp;&nbsp;");
        return headline + "<div style=\"margin-top: 6px; font-family: monospace\">" + rest + "</div>";
    }
}

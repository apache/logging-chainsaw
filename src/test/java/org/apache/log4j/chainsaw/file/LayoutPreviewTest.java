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
package org.apache.log4j.chainsaw.file;

import static org.junit.Assert.*;

import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.source.JavaLayoutConfiguration;
import org.junit.Test;

public class LayoutPreviewTest {
    @Test
    public void previewsComposeJsonWithoutChangingTheRawLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LayoutPreview();
            String line =
                    "\033[36mapi_1 |\033[0m {\"timeMillis\":123,\"loggerName\":\"api\",\"level\":\"WARN\",\"message\":\"a | b\"}";
            panel.samples.setText(line);
            for (String dialect : new String[] {"JSON Lines", "JSON paths"}) {
                panel.dialect.setSelectedItem(dialect);
                if (dialect.equals("JSON paths"))
                    panel.pattern.setText("time=timeMillis logger=loggerName level=level message=message");
                panel.preview();
                assertTrue(panel.hasApproval());
                assertEquals(line, panel.results.getValueAt(0, 0));
                assertTrue(panel.results.getValueAt(0, 1).toString().endsWith("a | b"));
            }
        });
    }

    @Test
    public void previewsOriginalComposeExample() throws Exception {
        // Apache Chainsaw #17. Keep the ANSI sequences and the padded service name.
        String line =
                "\033[36mapp_1                        |\033[0m 2023-01-09 19:59:02,911 DEBUG [org.apa.cam.pro.FilterProcessor]-{Camel (camel-1) thread #20 - Split}-Filter matches: true for exchange: Exchange[1B8CEEBBF0626A1-0000000000000007]";
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LayoutPreview();
            panel.pattern.setText("%d{yyyy-MM-dd HH:mm:ss,SSS} %p [%c]-{%t}-%m");
            panel.samples.setText(line);
            panel.preview();
            assertEquals(line, panel.results.getValueAt(0, 0));
            assertTrue(panel.hasApproval());
            assertEquals(
                    "2023-01-09 19:59:02,911  DEBUG  org.apa.cam.pro.FilterProcessor  [Camel (camel-1) thread #20 - Split]  Filter matches: true for exchange: Exchange[1B8CEEBBF0626A1-0000000000000007]",
                    panel.results.getValueAt(0, 1));
        });
    }

    @Test
    public void previewsCustomJsonPathsAndSavesOnlyCheckedMappings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LayoutPreview();
            panel.dialect.setSelectedItem("JSON paths");
            String paths = "time=at logger=app level=severity message=body.text";
            panel.pattern.setText(paths);
            String line = "{\"at\":123,\"app\":\"api\",\"severity\":\"WARN\",\"body\":{\"text\":\"slow\"}}";
            panel.samples.setText("[" + line + "]");
            panel.preview();
            assertFalse(panel.hasApproval());
            panel.samples.setText("[\n" + line + "\n]");
            panel.preview();
            assertFalse(panel.hasApproval());
            panel.samples.setText(line);
            panel.preview();
            assertTrue(panel.hasApproval());
            assertEquals("JSON", panel.bookmarkLayout().dialect());
            assertEquals(paths, panel.bookmarkLayout().pattern());
            assertTrue(panel.approvedLayout().preview(line).contains("slow"));
            panel.pattern.setText(paths + " thread=body");
            assertFalse(panel.hasApproval());
            panel.preview();
            assertFalse(panel.hasApproval());
        });
    }

    @Test
    public void dockerBookmarksKeepApprovedLogbackPatternsAndUseDetectionForJson() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LayoutPreview();
            assertThrows(IllegalStateException.class, panel::bookmarkLayout);
            panel.dialect.setSelectedIndex(1);
            panel.pattern.setText("%d{HH:mm:ss} %p %c - %m%n");
            panel.samples.setText("11:22:33 INFO api - hello");
            panel.preview();
            assertEquals("LOGBACK", panel.bookmarkLayout().dialect());
            assertEquals(panel.pattern.getText(), panel.bookmarkLayout().pattern());
            panel.dialect.setSelectedIndex(2);
            assertThrows(IllegalStateException.class, panel::bookmarkLayout);
            panel.samples.setText("{\"timeMillis\":1,\"loggerName\":\"api\",\"level\":\"WARN\",\"message\":\"slow\"}");
            panel.preview();
            assertEquals("", panel.bookmarkLayout().dialect());
            assertEquals("", panel.bookmarkLayout().pattern());
        });
    }

    @Test
    public void logbackImportUsesItsOwnDialectAndRequiresNewApproval() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LayoutPreview();
            panel.select(new JavaLayoutConfiguration.Output(
                    "APP",
                    "Console",
                    "PatternLayoutEncoder",
                    "%d{HH:mm:ss} %p %c | %mdc{id} - %m%n",
                    "",
                    org.apache.log4j.chainsaw.source.JavaLayout.Dialect.LOGBACK,
                    "dev"));
            assertEquals("Logback", panel.dialect.getSelectedItem());
            panel.samples.setText("11:22:33 INFO api | 42 - hello");
            panel.preview();
            assertTrue(panel.hasApproval());
            panel.dialect.setSelectedIndex(0);
            assertFalse(panel.hasApproval());
            panel.preview();
            assertFalse(panel.hasApproval());
        });
    }

    @Test
    public void selectingAnOutputRequiresMatchingSamplesAndDoesNotAffectOtherSources() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LayoutPreview();
            panel.dialect.setSelectedIndex(1);
            panel.select(new JavaLayoutConfiguration.Output(
                    "out", "Console", "PatternLayout", "%d{HH:mm:ss} %level %logger - %msg%n", ""));
            assertEquals(0, panel.dialect.getSelectedIndex());
            assertFalse(panel.hasApproval());
            panel.samples.setText("11:22:33 INFO api - hello");
            panel.preview();
            assertNotNull(panel.approvedLayout());
            assertTrue(panel.hasApproval());
            panel.select(new JavaLayoutConfiguration.Output("archive", "File", "JsonLayout", "", ""));
            assertFalse(panel.hasApproval());
            panel.preview();
            assertFalse(panel.hasApproval());
            panel.samples.setText("{\"timeMillis\":1,\"loggerName\":\"api\",\"level\":\"WARN\",\"message\":\"slow\"}");
            panel.preview();
            assertTrue(panel.hasApproval());
            assertNull(panel.approvedLayout());
            assertTrue(panel.results.getValueAt(0, 1).toString().contains("slow"));
            assertFalse(new LayoutPreview().hasApproval());
            panel.samples.setText("{}");
            assertFalse(panel.hasApproval());
            panel.preview();
            assertFalse(panel.hasApproval());
        });
    }

    @Test
    public void changingAnyInputRequiresAnotherPreview() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            LayoutPreview panel = new LayoutPreview();
            assertNull(panel.approvedLayout());
            panel.samples.setText("12:34:56.789 [main] INFO  orders.Api - started\nunmatched");
            panel.preview();
            assertNotNull(panel.approvedLayout());
            assertEquals(2, panel.results.getRowCount());
            assertEquals("unmatched", panel.results.getValueAt(1, 0));
            assertEquals("Raw line", panel.results.getValueAt(1, 1));
            panel.dialect.setSelectedIndex(1);
            assertNull(panel.approvedLayout());
            panel.preview();
            assertNotNull(panel.approvedLayout());
            panel.pattern.setText("%logger{4} %msg");
            assertNull(panel.approvedLayout());
            panel.preview();
            assertNull(panel.approvedLayout());
            panel.pattern.setText("%d{HH:mm:ss.SSS} [%thread] %-5level %logger - %msg%n");
            panel.preview();
            panel.samples.setText("invalid");
            assertNull(panel.approvedLayout());
            panel.preview();
            assertNull(panel.approvedLayout());
        });
    }
}

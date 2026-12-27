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

import java.awt.Font;
import java.awt.image.BufferedImage;
import org.junit.Test;

public class MessagePreviewTest {
    @Test
    public void previewCoversVisibleTextAndLeavesComplexAndWrappedLinesAlone() {
        var graphics = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics();
        try {
            var metrics = graphics.getFontMetrics(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            String line = "i".repeat(8192) + "needle";
            String preview = TableColorizingRenderer.preview(line, 640, metrics, false);
            assertTrue(line.startsWith(preview));
            assertTrue(metrics.stringWidth(preview) >= 640);
            assertTrue(preview.length() < line.length());
            assertSame(line, TableColorizingRenderer.preview(line, 640, metrics, true));
            String mixed = line + "مرحبا";
            assertSame(mixed, TableColorizingRenderer.preview(mixed, 640, metrics, false));
            assertEquals("short", TableColorizingRenderer.preview("short", 640, metrics, false));
            assertTrue(line.endsWith("needle"));
        } finally {
            graphics.dispose();
        }
    }
}

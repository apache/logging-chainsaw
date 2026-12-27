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
package org.apache.log4j.chainsaw.icons;

import static org.junit.Assert.assertTrue;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.junit.Test;

public class ToolbarIconTest {
    @Test
    public void paintsWithoutAComponentForTheMacScreenMenu() {
        for (var icon : ToolbarIcon.values()) {
            int width = icon.getIconWidth();
            int height = icon.getIconHeight();
            var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            try {
                icon.paintIcon(null, graphics, 0, 0);
            } finally {
                graphics.dispose();
            }
            assertTrue(
                    icon.name(),
                    Arrays.stream(image.getRGB(0, 0, width, height, null, 0, width))
                            .anyMatch(pixel -> (pixel >>> 24) != 0));
        }
    }
}

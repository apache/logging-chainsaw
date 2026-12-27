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

import static org.junit.Assert.*;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import org.junit.Test;

public class OverviewMarksTest {
    @Test
    public void preservesOverlapsOutlinesAndSearchMarksAtDifferentScales() {
        for (double scale : new double[] {1, 1.5, 2}) {
            for (int mode = 0; mode < 3; mode++) {
                var expected = render(false, scale, mode);
                var actual = render(true, scale, mode);
                assertArrayEquals(
                        "scale " + scale + ", mode " + mode,
                        expected.getRGB(0, 0, 40, 120, null, 0, 40),
                        actual.getRGB(0, 0, 40, 120, null, 0, 40));
            }
        }
    }

    private BufferedImage render(boolean combined, double scale, int mode) {
        var image = new BufferedImage(40, 120, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(scale, scale);
            g.setColor(mode == 0 ? Color.WHITE : Color.DARK_GRAY);
            g.fillRect(0, 0, 20, 60);
            g.clipRect(2, 3, 15, 51);
            if (mode == 1) g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (mode == 2) g.setComposite(AlphaComposite.SrcOver.derive(0.5f));
            Color original = g.getColor();
            var marks = combined ? new OverviewMarks(g) : null;
            Color[] colors = {Color.RED, Color.ORANGE, Color.BLUE, new Color(40, 120, 255, 90)};
            for (int layer = 0; layer < 3; layer++) {
                int width = layer == 2 ? 8 : 16;
                for (int i = 0; i < 600; i++) {
                    int y = i / 10;
                    int height = layer == 0 ? 1 : 6;
                    Color color = layer == 2 ? Color.BLACK : colors[i % colors.length];
                    if (combined) {
                        marks.add(color, y, height, width);
                    } else {
                        // Original drawEvent geometry and paint order.
                        g.setColor(color);
                        g.fillRect(1, y + height / 2, width, height);
                        if (height >= 3) {
                            g.setColor(color.darker());
                            g.drawRect(1, y + height / 2, width, height);
                        }
                    }
                }
            }
            if (combined) {
                marks.flush();
                assertEquals(original, g.getColor());
            }
        } finally {
            g.dispose();
        }
        return image;
    }
}

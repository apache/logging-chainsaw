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

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/** Keeps at most one pending mark during a single paint of the event overview. */
final class OverviewMarks {
    private final Graphics graphics;
    private final boolean opaqueEdges;
    private Color color;
    private int y;
    private int height;
    private int width;

    OverviewMarks(Graphics graphics) {
        this.graphics = graphics;
        opaqueEdges = graphics instanceof Graphics2D g
                && AlphaComposite.SrcOver.equals(g.getComposite())
                && g.getRenderingHint(RenderingHints.KEY_ANTIALIASING) != RenderingHints.VALUE_ANTIALIAS_ON;
    }

    void add(Color next, int location, int height, int width) {
        // Only a fully opaque replacement with identical bounds can hide the previous mark.
        if (!opaqueEdges
                || (color != null && color.getAlpha() != 255)
                || next.getAlpha() != 255
                || location != y
                || this.height != height
                || this.width != width) {
            flush();
        }
        color = next;
        y = location;
        this.height = height;
        this.width = width;
    }

    void flush() {
        if (color == null) return;
        int top = y + height / 2;
        Color original = graphics.getColor();
        graphics.setColor(color);
        graphics.fillRect(1, top, width, height);
        if (height >= 3) {
            graphics.setColor(color.darker());
            graphics.drawRect(1, top, width, height);
        }
        graphics.setColor(original);
        color = null;
    }
}

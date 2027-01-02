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

import java.awt.*;
import java.awt.geom.Path2D;
import javax.swing.*;

/** Main toolbar glyphs in logical pixels. Swing supplies the display scale. */
public enum ToolbarIcon implements Icon {
    FIND_PREVIOUS("Find previous"),
    FIND_NEXT("Find next"),
    OPEN("Open and follow"),
    CONTAINER("Docker"),
    KUBERNETES("Kubernetes"),
    GITHUB("GitHub"),
    TERMINAL("SSH"),
    STOP("Stop reading"),
    UNDOCK("Undock tab"),
    PAUSE("Pause incoming events"),
    CYCLIC("Cyclic history"),
    DETAILS("Event details"),
    TREE("Logger tree"),
    BOTTOM("Scroll to bottom"),
    PREFERENCES("Tab preferences"),
    SAVE("Save as"),
    DOCK("Dock"),
    INFO("Information"),
    HELP("Help"),
    EDIT("Edit"),
    CUT("Cut"),
    COPY("Copy"),
    HOME("Home"),
    BACK("Back"),
    ZOOM_IN("Focus"),
    ZOOM_OUT("Ignore"),
    DEBUG("Debug"),
    CLEAR("Clear events");

    private final String label;

    ToolbarIcon(String label) {
        this.label = label;
    }

    public void install(AbstractButton button) {
        button.setHideActionText(true);
        button.setMargin(new Insets(6, 9, 6, 9));
        if (button instanceof JButton && UIManager.getLookAndFeel().getID().equals("Aqua")) {
            button.setBorderPainted(false);
        }
        button.setIcon(this);
        button.setDisabledIcon(this);
        button.setDisabledSelectedIcon(this);
        button.getAccessibleContext().setAccessibleName(label);
    }

    @Override
    public int getIconWidth() {
        return 20;
    }

    @Override
    public int getIconHeight() {
        return 20;
    }

    @Override
    public void paintIcon(Component component, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.translate(x, y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setStroke(new BasicStroke(1.65f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            // Aqua renders screen menu icons without a Swing component.
            g.setColor(component == null ? UIManager.getColor("MenuItem.foreground") : component.getForeground());
            if (component != null && !component.isEnabled()) g.setComposite(AlphaComposite.SrcOver.derive(0.38f));
            switch (this) {
                case FIND_PREVIOUS:
                    line(g, 5, 12, 10, 7, 15, 12);
                    break;
                case FIND_NEXT:
                    line(g, 5, 8, 10, 13, 15, 8);
                    break;
                case CONTAINER:
                    line(g, 2, 6, 10, 2, 18, 6, 18, 14, 10, 18, 2, 14, 2, 6, 10, 10, 18, 6);
                    line(g, 10, 10, 10, 18);
                    break;
                case KUBERNETES:
                    g.drawOval(7, 1, 6, 6);
                    g.drawOval(1, 13, 6, 6);
                    g.drawOval(13, 13, 6, 6);
                    line(g, 9, 7, 5, 13);
                    line(g, 11, 7, 15, 13);
                    line(g, 7, 16, 13, 16);
                    break;
                case GITHUB:
                    g.drawOval(3, 1, 5, 5);
                    g.drawOval(3, 14, 5, 5);
                    g.drawOval(13, 4, 5, 5);
                    line(g, 5, 6, 5, 14);
                    line(g, 15, 9, 15, 11, 5, 12);
                    break;
                case TERMINAL:
                    g.drawRoundRect(1, 3, 18, 14, 3, 3);
                    line(g, 5, 7, 8, 10, 5, 13);
                    line(g, 11, 13, 15, 13);
                    break;
                case OPEN:
                    line(g, 2, 16, 2, 4, 8, 4, 10, 6, 16, 6, 16, 9);
                    line(g, 2, 16, 5, 9, 18, 9, 15, 16, 2, 16);
                    break;
                case STOP:
                    g.fillRoundRect(4, 4, 12, 12, 3, 3);
                    break;
                case UNDOCK:
                    line(g, 9, 5, 3, 5, 3, 17, 15, 17, 15, 11);
                    line(g, 11, 3, 17, 3, 17, 9);
                    g.drawLine(17, 3, 9, 11);
                    break;
                case PAUSE:
                    g.fillRoundRect(5, 3, 3, 14, 2, 2);
                    g.fillRoundRect(12, 3, 3, 14, 2, 2);
                    break;
                case CYCLIC:
                    g.drawArc(3, 3, 14, 14, 24, 144);
                    g.drawArc(3, 3, 14, 14, 204, 144);
                    line(g, 3, 4, 3, 9, 8, 9);
                    line(g, 17, 16, 17, 11, 12, 11);
                    break;
                case DETAILS:
                    g.drawRoundRect(2, 3, 16, 14, 3, 3);
                    g.drawLine(2, 11, 18, 11);
                    g.drawLine(5, 14, 10, 14);
                    break;
                case TREE:
                    g.drawRoundRect(2, 2, 5, 5, 2, 2);
                    line(g, 4, 7, 4, 16, 10, 16);
                    g.drawLine(4, 10, 10, 10);
                    g.drawRoundRect(10, 8, 7, 4, 2, 2);
                    g.drawRoundRect(10, 14, 7, 4, 2, 2);
                    break;
                case BOTTOM:
                    g.drawLine(10, 2, 10, 13);
                    line(g, 5, 8, 10, 13, 15, 8);
                    g.drawLine(3, 17, 17, 17);
                    break;
                case PREFERENCES:
                    g.drawLine(3, 6, 5, 6);
                    g.drawOval(5, 4, 4, 4);
                    g.drawLine(9, 6, 17, 6);
                    g.drawLine(3, 14, 11, 14);
                    g.drawOval(11, 12, 4, 4);
                    g.drawLine(15, 14, 17, 14);
                    break;
                case SAVE:
                    line(g, 3, 3, 14, 3, 17, 6, 17, 17, 3, 17, 3, 3);
                    line(g, 6, 3, 6, 8, 13, 8, 13, 3);
                    line(g, 6, 17, 6, 12, 14, 12, 14, 17);
                    break;
                case DOCK:
                    line(g, 9, 5, 3, 5, 3, 17, 15, 17, 15, 11);
                    line(g, 8, 7, 8, 12, 13, 12);
                    g.drawLine(17, 3, 8, 12);
                    break;
                case DEBUG:
                    g.drawRoundRect(6, 5, 8, 12, 7, 7);
                    line(g, 7, 2, 9, 5);
                    line(g, 13, 2, 11, 5);
                    for (int i = 8; i <= 14; i += 3) {
                        g.drawLine(3, i, 6, i);
                        g.drawLine(14, i, 17, i);
                    }
                    break;
                case INFO:
                    g.drawOval(2, 2, 16, 16);
                    g.fillOval(9, 5, 2, 2);
                    g.drawLine(10, 9, 10, 14);
                    break;
                case HELP:
                    g.drawOval(2, 2, 16, 16);
                    g.drawArc(7, 5, 6, 5, -90, 270);
                    g.drawLine(10, 10, 10, 11);
                    g.fillOval(9, 13, 2, 2);
                    break;
                case EDIT:
                    line(g, 3, 17, 4, 12, 14, 2, 18, 6, 8, 16, 3, 17);
                    line(g, 11, 5, 15, 9);
                    break;
                case CUT:
                    g.drawOval(2, 12, 5, 5);
                    g.drawOval(13, 12, 5, 5);
                    g.drawLine(6, 13, 16, 3);
                    g.drawLine(14, 13, 4, 3);
                    break;
                case COPY:
                    g.drawRoundRect(7, 7, 10, 11, 2, 2);
                    line(g, 4, 13, 3, 13, 3, 2, 13, 2, 13, 4);
                    break;
                case HOME:
                    line(g, 2, 9, 10, 2, 18, 9);
                    line(g, 4, 8, 4, 17, 8, 17, 8, 12, 12, 12, 12, 17, 16, 17, 16, 8);
                    break;
                case BACK:
                    line(g, 9, 4, 3, 10, 9, 16);
                    g.drawLine(3, 10, 17, 10);
                    break;
                case ZOOM_IN:
                case ZOOM_OUT:
                    g.drawOval(2, 2, 12, 12);
                    g.drawLine(13, 13, 18, 18);
                    g.drawLine(5, 8, 11, 8);
                    if (this == ZOOM_IN) g.drawLine(8, 5, 8, 11);
                    break;
                case CLEAR:
                    g.drawLine(3, 5, 17, 5);
                    line(g, 7, 5, 8, 2, 12, 2, 13, 5);
                    line(g, 5, 5, 6, 18, 14, 18, 15, 5);
                    g.drawLine(9, 9, 9, 14);
                    g.drawLine(11, 9, 11, 14);
                    break;
            }
        } finally {
            g.dispose();
        }
    }

    private static void line(Graphics2D g, int x, int y, int... points) {
        Path2D path = new Path2D.Float();
        path.moveTo(x, y);
        for (int i = 0; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        g.draw(path);
    }
}

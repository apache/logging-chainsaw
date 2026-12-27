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

import java.awt.Component;
import javax.swing.JSplitPane;

/** Keep the sidebar and details sizes independent of the table size. */
final class LogSplitPane extends JSplitPane {
    enum Placement {
        AUTO("Auto"),
        BELOW("Below"),
        RIGHT("Right");
        private final String label;

        Placement(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private Placement placement = Placement.AUTO;
    private final boolean details;
    private int rightWidth = -1;
    private int manualSize;
    private int previousSpace = -1;
    private int previousLocation = -1;
    private int legacyLocation;

    LogSplitPane(int orientation, Component first, Component second, int manualSize, int legacyLocation) {
        super(orientation, first, second);
        details = orientation == VERTICAL_SPLIT;
        this.manualSize = manualSize;
        this.legacyLocation = legacyLocation;
        setContinuousLayout(true);
        setResizeWeight(orientation == VERTICAL_SPLIT ? 1 : 0);
    }

    void setPlacement(Placement placement) {
        this.placement = placement;
        revalidate();
        repaint();
    }

    Placement placement() {
        return placement;
    }

    int rightWidth() {
        return rightWidth;
    }

    void restoreRightWidth(int width) {
        rightWidth = width;
    }

    int manualSize() {
        return manualSize;
    }

    @Override
    public void doLayout() {
        boolean right =
                details && (placement == Placement.RIGHT || (placement == Placement.AUTO && getWidth() >= 1400));
        int orientation = details && !right ? VERTICAL_SPLIT : HORIZONTAL_SPLIT;
        if (getOrientation() != orientation) {
            setOrientation(orientation);
            previousSpace = -1;
        }
        int saved = right ? rightWidth : manualSize;
        int space = (orientation == VERTICAL_SPLIT ? getHeight() : getWidth()) - getDividerSize();
        if (space <= 0
                || !getLeftComponent().isVisible()
                || !getRightComponent().isVisible()) {
            previousSpace = -1;
            super.doLayout();
            return;
        }
        if (space != previousSpace) {
            if (!right && legacyLocation > 0) {
                manualSize = Math.max(100, space - legacyLocation);
                saved = manualSize;
                legacyLocation = 0;
            }
            int automatic = details ? Math.min(180, Math.max(154, space / 5)) : Math.min(180, Math.max(140, space / 7));
            if (right) automatic = space / 3;
            int size = saved >= 0 ? saved : automatic;
            // Keep the table usable after resizing a window with a large saved pane.
            int limit = details && !right && getWidth() < 700 ? space / 2 : space / 3;
            size = Math.min(size, saved >= 0 ? space * 2 / 3 : limit);
            setDividerLocation(details ? space - size : size);
        } else if (getDividerLocation() != previousLocation) {
            if (right) rightWidth = space - getDividerLocation();
            else manualSize = details ? space - getDividerLocation() : getDividerLocation();
        }
        super.doLayout();
        previousSpace = space;
        previousLocation = getDividerLocation();
    }
}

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

import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;

/** Let the detail controls use additional rows instead of shrinking the trace search fields. */
final class DetailToolbarLayout extends FlowLayout {
    DetailToolbarLayout() {
        super(LEADING, 2, 0);
    }

    @Override
    public Dimension preferredLayoutSize(Container bar) {
        var insets = bar.getInsets();
        // BorderLayout measures the header before assigning its new width to the toolbar.
        int width = bar.getParent() != null && bar.getParent().getWidth() > 0
                ? bar.getParent().getWidth()
                : bar.getWidth();
        int available = width - insets.left - insets.right - 2 * getHgap();
        if (available <= 0) return super.preferredLayoutSize(bar);
        int height = insets.top + insets.bottom;
        int lineHeight = 0;
        int used = 0;
        for (var item : bar.getComponents()) {
            if (!item.isVisible()) continue;
            var size = item.getPreferredSize();
            if (used > 0 && used + getHgap() + size.width > available) {
                height += lineHeight;
                lineHeight = used = 0;
            }
            used += (used == 0 ? 0 : getHgap()) + size.width;
            lineHeight = Math.max(lineHeight, size.height);
        }
        return new Dimension(width, height + lineHeight);
    }
}

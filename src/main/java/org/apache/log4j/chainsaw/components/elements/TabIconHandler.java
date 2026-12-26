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
package org.apache.log4j.chainsaw.components.elements;

import javax.swing.*;
import org.apache.log4j.chainsaw.EventCountListener;
import org.apache.log4j.chainsaw.components.tabbedpane.ChainsawTabbedPane;
import org.apache.log4j.chainsaw.icons.ChainsawIcons;

public class TabIconHandler implements EventCountListener {
    private final java.awt.Component panel;
    private final ChainsawTabbedPane tabbedPane;
    ImageIcon HAS_EVENTS = new ImageIcon(ChainsawIcons.INFO);

    public TabIconHandler(java.awt.Component panel, ChainsawTabbedPane tabbedPane) {
        this.panel = panel;
        this.tabbedPane = tabbedPane;
    }

    @Override
    public void eventCountChanged(int currentCount, int totalCount) {
        int index = tabbedPane.indexOfComponent(panel);
        if (totalCount > 0
                && index >= 0
                && tabbedPane.getSelectedIndex() != index
                && tabbedPane.getIconAt(index) == null) {
            tabbedPane.setIconAt(index, HAS_EVENTS);
        }
    }
}

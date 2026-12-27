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

import java.awt.event.ActionEvent;
import javax.swing.*;

final class InvestigationFocus {
    private InvestigationFocus() {}

    static void install(JComponent logger, JComponent events, JComponent details, JTextField find, JTextField refine) {
        events.getAccessibleContext().setAccessibleName("Events");
        find.getAccessibleContext().setAccessibleName("Find");
        refine.getAccessibleContext().setAccessibleName("Refine");
        JComponent[] panes = {logger, events, details};
        for (var source : new JComponent[] {logger, events, details, find, refine}) {
            bind(source, "F6", panes, 1);
            bind(source, "shift F6", panes, -1);
        }
    }

    private static void bind(JComponent source, String stroke, JComponent[] panes, int direction) {
        source.getInputMap().put(KeyStroke.getKeyStroke(stroke), stroke);
        source.getActionMap().put(stroke, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                int index = source == panes[2] ? 2 : source == panes[1] ? 1 : 0;
                for (int step = 1; step < panes.length; step++) {
                    var target = panes[Math.floorMod(index + direction * step, panes.length)];
                    if (target.isShowing() && target.isEnabled() && target.requestFocusInWindow()) return;
                }
            }
        });
    }
}

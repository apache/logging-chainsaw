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

import java.awt.*;
import javax.swing.*;

final class CloudWatchLogsPicker extends JPanel {
    final JTextField region = new JTextField();
    final JTextField group = new JTextField();
    final JTextField stream = new JTextField();
    final JButton open = new JButton("Follow stream");
    final JButton save = new JButton("☆ Bookmark and open…");
    final JLabel status = new JLabel(" ");

    CloudWatchLogsPicker() {
        super(new BorderLayout(8, 14));
        setBorder(BorderFactory.createEmptyBorder(18, 18, 18, 18));
        var fields = new JPanel(new GridLayout(3, 1, 0, 10));
        fields.add(row("Region", region));
        fields.add(row("Log group", group));
        fields.add(row("Log stream", stream));
        add(fields, BorderLayout.NORTH);
        add(status, BorderLayout.CENTER);
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.add(save);
        actions.add(open);
        add(actions, BorderLayout.SOUTH);
    }

    private static JPanel row(String title, JComponent field) {
        var line = new JPanel(new BorderLayout(10, 0));
        var label = new JLabel(title);
        label.setLabelFor(field);
        label.setPreferredSize(new Dimension(110, 30));
        field.setPreferredSize(new Dimension(350, 32));
        line.add(label, BorderLayout.WEST);
        line.add(field, BorderLayout.CENTER);
        return line;
    }

    CloudWatchLogs.Target target() {
        try {
            return new CloudWatchLogs.Target(
                    region.getText().strip(),
                    group.getText().strip(),
                    stream.getText().strip());
        } catch (IllegalArgumentException invalid) {
            status.setText(invalid.getMessage());
            return null;
        }
    }
}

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
package org.apache.log4j.chainsaw.components.splash;

import java.awt.*;
import java.io.IOException;
import java.util.Properties;
import javax.swing.*;

class ChainsawSplash extends JWindow {
    ChainsawSplash() {
        Image artwork =
                new ImageIcon(ChainsawSplash.class.getResource("/org/apache/log4j/chainsaw/splash.png")).getImage();
        JPanel panel = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D graphics = (Graphics2D) g.create();
                try {
                    graphics.setRenderingHint(
                            RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(artwork, 0, 0, getWidth(), getHeight(), this);
                } finally {
                    graphics.dispose();
                }
            }
        };
        panel.setPreferredSize(new Dimension(560, 315));
        panel.getAccessibleContext()
                .setAccessibleName("Chainsaw. Cutting through the noise since 2001. Apache Logging Services.");
        JLabel version = new JLabel(buildVersion(), SwingConstants.CENTER);
        version.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        version.setForeground(new Color(0xD4EDCB));
        panel.setBorder(BorderFactory.createEmptyBorder(0, 0, 26, 0));
        panel.add(version, BorderLayout.SOUTH);
        setContentPane(panel);
        pack();
    }

    private static String buildVersion() {
        var build = new Properties();
        try (var stream = ChainsawSplash.class.getResourceAsStream("/chainsaw-build.properties")) {
            if (stream != null) build.load(stream);
        } catch (IOException ignored) {
            // The splash must also work outside a Maven build.
        }
        String version = build.getProperty("version", "");
        return version.isBlank() || version.contains("${") ? "Development build" : version;
    }
}

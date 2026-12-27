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

import java.awt.Color;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.*;

/**
 * @author Paul Smith &lt;psmith@apache.org&gt;
 */
public class ChainsawIcons {
    public static final List<Image> APPLICATION_ICONS = List.of(
            new ImageIcon(ChainsawIcons.class.getResource("chainsaw-512.png")).getImage(),
            new ImageIcon(ChainsawIcons.class.getResource("/org/apache/log4j/chainsaw/logo.png")).getImage(),
            new ImageIcon(ChainsawIcons.class.getResource("chainsaw-32.png")).getImage(),
            new ImageIcon(ChainsawIcons.class.getResource("chainsaw-16.png")).getImage());

    public static final Image FOCUS_ON_ICON = cursor(ToolbarIcon.ZOOM_IN);
    public static final Image IGNORE_ICON = cursor(ToolbarIcon.ZOOM_OUT);

    private static Image cursor(ToolbarIcon icon) {
        var image = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            var label = new JLabel();
            label.setForeground(Color.BLACK);
            icon.paintIcon(label, graphics, 2, 2);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private ChainsawIcons() {}
}

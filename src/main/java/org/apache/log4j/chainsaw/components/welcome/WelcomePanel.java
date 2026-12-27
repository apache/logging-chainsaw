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
package org.apache.log4j.chainsaw.components.welcome;

import java.awt.*;
import java.io.IOException;
import java.net.URL;
import java.util.Stack;
import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import org.apache.log4j.chainsaw.JTextComponentFormatter;
import org.apache.log4j.chainsaw.components.elements.SmallButton;
import org.apache.log4j.chainsaw.icons.ChainsawIcons;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Native start tab with a separate card for links from Help. */
public class WelcomePanel extends JPanel {
    private final Logger logger = LogManager.getLogger(WelcomePanel.class);
    private final Stack<URL> urlStack = new Stack<>();
    private final JEditorPane textInfo = new JEditorPane();
    private final URLToolbar urlToolbar = new URLToolbar();
    private final CardLayout cards = new CardLayout();

    public WelcomePanel(JComponent start) {
        setLayout(cards);
        add(start, "start");
        var help = new JPanel(new BorderLayout());
        help.add(urlToolbar, BorderLayout.NORTH);
        help.add(new JScrollPane(textInfo));
        add(help, "help");
        textInfo.setEditable(false);
        textInfo.getAccessibleContext().setAccessibleName("Help");
        textInfo.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) setURL(e.getURL());
        });
    }

    public void setURL(URL url) {
        URL previous = textInfo.getPage();
        if (previous != null) urlStack.push(previous);
        showHelp(url);
    }

    private void showHelp(URL url) {
        try {
            textInfo.setPage(url);
            JTextComponentFormatter.applySystemFontAndSize(textInfo);
            urlToolbar.updateToolbar();
            cards.show(this, "help");
        } catch (IOException e) {
            logger.error(e, e);
        }
    }

    private class URLToolbar extends JToolBar {
        JButton previousButton;

        private URLToolbar() {
            setFloatable(false);

            JButton home = new SmallButton.Builder()
                    .iconUrl(ChainsawIcons.ICON_HOME)
                    .action(() -> {
                        cards.show(WelcomePanel.this, "start");
                        urlStack.clear();
                    })
                    .shortDescription("Home")
                    .build();

            add(home);

            addSeparator();

            previousButton = new SmallButton.Builder()
                    .iconUrl(ChainsawIcons.ICON_BACK)
                    .shortDescription("Back")
                    .disabled()
                    .action(() -> {
                        if (urlStack.isEmpty()) {
                            return;
                        }

                        showHelp(urlStack.pop());
                    })
                    .build();

            add(previousButton);

            addSeparator();
            updateToolbar();
        }

        void updateToolbar() {
            previousButton.setEnabled(!urlStack.isEmpty());
        }
    }

    /**
     * @return tooolbar
     */
    public JToolBar getToolbar() {
        return urlToolbar;
    }
}

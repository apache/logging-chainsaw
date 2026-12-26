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

import static org.junit.Assert.*;

import java.awt.event.ActionEvent;
import java.nio.charset.StandardCharsets;
import javax.swing.*;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.layout.DefaultLayoutFactory;
import org.junit.Test;

public class DesktopAccessTest {
    @Test
    public void welcomeAndDetailsAvoidAccessibleHtmlTables() throws Exception {
        try (var stream = ChainsawConstants.WELCOME_URL.openStream()) {
            checkLayout(new String(stream.readAllBytes(), StandardCharsets.UTF_8), "Open logs");
        }
        var layout = new org.apache.log4j.chainsaw.layout.EventDetailLayout();
        layout.setConversionPattern(DefaultLayoutFactory.getDefaultPatternLayout());
        var event = new org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder()
                .setLogger("shop.Checkout")
                .setLevel(org.apache.log4j.chainsaw.logevents.Level.INFO)
                .setTimestamp(java.time.Instant.EPOCH)
                .setMessage("Checking order")
                .create();
        checkLayout(layout.format(event), "shop.Checkout");
        checkLayout(DefaultLayoutFactory.getFullPatternLayout(), "Throwable");
    }

    private void checkLayout(String html, String label) throws Exception {
        var kit = new HTMLEditorKit();
        var doc = (HTMLDocument) kit.createDefaultDocument();
        kit.read(new java.io.StringReader(html), doc, 0);
        assertTrue(doc.getText(0, doc.getLength()).contains(label));
        var elements = new javax.swing.text.ElementIterator(doc);
        for (var el = elements.first(); el != null; el = elements.next()) {
            assertNotEquals(label, HTML.Tag.TABLE.toString(), el.getName());
        }
    }

    @Test
    public void keyboardCyclesVisiblePanesWithoutChangingSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var logger = new Target();
            var events = new Target();
            var details = new Target();
            var find = new JTextField();
            var refine = new JTextField();
            InvestigationFocus.install(logger, events, details, find, refine);
            assertEquals("Events", events.getAccessibleContext().getAccessibleName());
            assertEquals("Find", find.getAccessibleContext().getAccessibleName());
            assertEquals("Refine", refine.getAccessibleContext().getAccessibleName());
            press(logger, "F6");
            assertEquals(1, events.requests);
            press(events, "F6");
            assertEquals(1, details.requests);
            press(details, "F6");
            assertEquals(1, logger.requests);
            details.setVisible(false);
            press(events, "F6");
            assertEquals(2, logger.requests);
            press(logger, "shift F6");
            assertEquals(2, events.requests);
            press(refine, "F6");
            assertEquals(3, events.requests);
            logger.setEnabled(false);
            press(events, "F6");
            assertEquals(3, events.requests);
        });
    }

    static void press(JComponent source, String stroke) {
        var key = source.getInputMap().get(KeyStroke.getKeyStroke(stroke));
        assertNotNull(stroke, key);
        source.getActionMap().get(key).actionPerformed(new ActionEvent(source, 0, stroke));
    }

    private static class Target extends JTextField {
        int requests;

        @Override
        public boolean isShowing() {
            return isVisible();
        }

        @Override
        public boolean requestFocusInWindow() {
            requests++;
            return true;
        }
    }
}

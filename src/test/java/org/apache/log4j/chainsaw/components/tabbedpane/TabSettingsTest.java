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
package org.apache.log4j.chainsaw.components.tabbedpane;

import static org.junit.Assert.*;

import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TabSettingsTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void startupDoesNotRequireGenson() {
        assertNull(getClass().getClassLoader().getResource("com/owlike/genson/Genson.class"));
    }

    @Test
    public void startupIgnoresLegacyFlagsAndKeepsDiagnosticsAvailable() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        String previous = System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            var legacy = Files.createDirectory(home.getRoot().toPath().resolve(".chainsaw"))
                    .resolve("tab-settings.json");
            String flags = "{\"welcome\":false,\"zeroconf\":true,\"chainsawLog\":true}";
            for (boolean existing : new boolean[] {false, true}) {
                if (existing) Files.writeString(legacy, flags);
                SwingUtilities.invokeAndWait(() -> {
                    var settings = new SettingsManager();
                    var ui = new LogUI(settings);
                    try {
                        ui.activateViewer();
                        assertTrue(ui.getSources().isEmpty());
                        assertEquals(1, ui.getTabbedPane().getTabCount());
                        assertEquals("New Tab", ui.getTabbedPane().getTitleAt(0));
                        ui.showChainsawLogs();
                        assertNotNull(ui.getCurrentLogPanel());
                        settings.saveAllSettings();
                    } finally {
                        ui.dispose();
                    }
                });
                if (existing) assertEquals(flags, Files.readString(legacy));
                else assertFalse(Files.exists(legacy));
            }
        } finally {
            System.setProperty("user.home", previous);
        }
    }
}

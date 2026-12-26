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
package org.apache.log4j.chainsaw.prefs;

import static org.junit.Assert.*;

import java.nio.file.Files;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SettingsManagerTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private String previousHome;

    @Before
    public void isolateSettings() {
        previousHome = System.setProperty("user.home", home.getRoot().getAbsolutePath());
    }

    @After
    public void restoreHome() {
        System.setProperty("user.home", previousHome);
    }

    @Test
    public void savesDefaultsAndChangesOnlyToTheUserDirectory() {
        var settings = new SettingsManager();
        var global = settings.getGlobalConfiguration();
        assertEquals(50000, global.getInt("cyclicBufferSize"));
        var orders = settings.getTabSettings("orders");
        assertFalse(orders.getBoolean("logpanel.paused"));
        global.setProperty("cyclicBufferSize", 3200);
        orders.setProperty("logpanel.paused", true);
        settings.releaseTab("orders");
        assertNotSame(orders, settings.getTabSettings("orders"));
        assertTrue(settings.getTabSettings("orders").getBoolean("logpanel.paused"));
        assertFalse(settings.getTabSettings("payments").getBoolean("logpanel.paused"));
        settings.saveGlobalSettings();
        var restored = new SettingsManager();
        assertEquals(3200, restored.getGlobalConfiguration().getInt("cyclicBufferSize"));
        assertTrue(restored.getTabSettings("orders").getBoolean("logpanel.paused"));
    }

    @Test
    public void preservesExistingListsAndOverridesAcrossSaveAll() throws Exception {
        var dir = Files.createDirectory(home.getRoot().toPath().resolve(".chainsaw"));
        Files.writeString(dir.resolve("chainsaw.global.properties"), "mode=global\nshared=yes\n");
        Files.writeString(dir.resolve("orders-tab.properties"), "mode=local\nfilters=api,orders\\,west\n");
        var settings = new SettingsManager();
        var tab = settings.getTabSettings("orders");
        assertArrayEquals(new String[] {"api", "orders,west"}, tab.getStringArray("filters"));
        tab.addProperty("filters", "payments");
        settings.saveAllSettings();
        var restored = new SettingsManager();
        var combined = restored.getCombinedTabSettings("orders");
        assertEquals("local", combined.getString("mode"));
        assertEquals("yes", combined.getString("shared"));
        assertArrayEquals(
                new String[] {"api", "orders,west", "payments"},
                restored.getTabSettings("orders").getStringArray("filters"));
    }

    @Test
    public void keepsPathLikeTabNamesInTheSettingsDirectory() {
        var settings = new SettingsManager();
        settings.getTabSettings("../orders").setProperty("mode", "remote");
        settings.releaseTab("../orders");
        assertFalse(Files.exists(home.getRoot().toPath().resolve("orders-tab.properties")));
        assertEquals("remote", new SettingsManager().getTabSettings("../orders").getString("mode"));
        assertNull(settings.getTabSettings("orders").getString("mode"));
    }
}

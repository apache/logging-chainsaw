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
        Files.writeString(
                dir.resolve("orders-tab.properties"), "mode=local\nlogpanel.hiddenLoggers=api,orders\\,west\n");
        var settings = new SettingsManager();
        var tab = settings.getTabSettings("orders");
        assertArrayEquals(new String[] {"api", "orders,west"}, tab.getStringArray("logpanel.hiddenLoggers"));
        tab.setProperty("logpanel.hiddenLoggers", java.util.List.of("api", "orders,west", "payments"));
        settings.saveAllSettings();
        var restored = new SettingsManager();
        var combined = restored.getCombinedTabSettings("orders");
        assertEquals("local", combined.getString("mode"));
        assertEquals("yes", combined.getString("shared"));
        assertArrayEquals(
                new String[] {"api", "orders,west", "payments"},
                restored.getTabSettings("orders").getStringArray("logpanel.hiddenLoggers"));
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

    @Test
    public void preservesRepeatedLegacyKeysAndLiteralCommas() throws Exception {
        var dir = Files.createDirectory(home.getRoot().toPath().resolve(".chainsaw"));
        Files.writeString(
                dir.resolve("old-tab.properties"),
                "defaultColumnNames=one\ndefaultColumnNames=two,three\\,four\ncolor=#123456\nmode=RIGHT\n");
        var settings = new SettingsManager();
        var tab = settings.getTabSettings("old");
        assertArrayEquals(new String[] {"one", "two", "three,four"}, tab.getStringArray("defaultColumnNames"));
        assertEquals(java.awt.Color.decode("#123456"), tab.getColor("color", java.awt.Color.WHITE));
        assertEquals(Side.RIGHT, tab.getEnum("mode", Side.AUTO));
        tab.setProperty("pattern", "HH:mm:ss,SSS");
        settings.saveAllSettings();
        var loaded = new SettingsManager().getTabSettings("old");
        assertEquals("HH:mm:ss,SSS", loaded.getString("pattern"));
        assertArrayEquals(new String[] {"one", "two", "three,four"}, loaded.getStringArray("defaultColumnNames"));
    }

    private enum Side {
        AUTO,
        RIGHT
    }

    @Test
    public void doesNotReplaceBrokenPreferences() throws Exception {
        var dir = Files.createDirectory(home.getRoot().toPath().resolve(".chainsaw"));
        var file = dir.resolve("chainsaw.global.properties");
        Files.writeString(file, "bad=\\uqqqq\n");
        new SettingsManager().saveGlobalSettings();
        assertEquals("bad=\\uqqqq\n", Files.readString(file));
    }

    @Test
    public void configurationLibraryIsAbsent() {
        assertNull(getClass()
                .getClassLoader()
                .getResource("org/apache/commons/configuration2/AbstractConfiguration.class"));
    }

    @Test
    public void updatesNotifyWithTheOriginalType() {
        var config = new SettingsManager().getGlobalConfiguration();
        var values = new java.util.ArrayList<Object>();
        config.addEventListener(change -> values.add(change.getNewValue()));
        config.setProperty("count", 42);
        config.setProperty("visible", false);
        assertEquals(java.util.List.of(42, false), values);
    }

    @Test
    public void backsUpLegacyPreferencesOnlyOnce() throws Exception {
        var dir = Files.createDirectory(home.getRoot().toPath().resolve(".chainsaw"));
        var file = dir.resolve("orders-tab.properties");
        var backup = dir.resolve("orders-tab.properties.bak");
        String original = "# previous preferences\npattern=HH:mm:ss,SSS\n";
        Files.writeString(file, original);
        var settings = new SettingsManager();
        var tab = settings.getTabSettings("orders");
        assertEquals("HH:mm:ss,SSS", tab.getString("pattern"));
        tab.setProperty("path", "C:\\logs\\a,b");
        settings.saveAllSettings();
        assertEquals(original, Files.readString(backup));
        assertFalse(Files.exists(dir.resolve("chainsaw.global.properties.bak")));
        var restored = new SettingsManager();
        assertEquals("C:\\logs\\a,b", restored.getTabSettings("orders").getString("path"));
        restored.saveAllSettings();
        assertEquals(original, Files.readString(backup));
        assertFalse(Files.exists(dir.resolve("chainsaw.global.properties.bak")));
    }

    @Test
    public void onlyListsRequireSpecialDecoding() throws Exception {
        var settings = new SettingsManager();
        var tab = settings.getTabSettings("demo");
        var names = java.util.List.of("abc", "def,ghi", "ä", "abc\\foo", "", " spaced ");
        tab.setProperty("logpanel.hiddenLoggers", names);
        tab.setProperty("dateFormatPattern", "HH:mm:ss,SSS");
        tab.setProperty("path", "C:\\logs\\a,b");
        settings.releaseTab("demo");
        var raw = new java.util.Properties();
        try (var in = Files.newInputStream(home.getRoot().toPath().resolve(".chainsaw/demo-tab.properties"))) {
            raw.load(in);
        }
        assertEquals("HH:mm:ss,SSS", raw.getProperty("dateFormatPattern"));
        assertEquals("C:\\logs\\a,b", raw.getProperty("path"));
        assertEquals(names, settings.getTabSettings("demo").getList("logpanel.hiddenLoggers", java.util.List.of()));
    }
}

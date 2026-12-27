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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * SettingManager allows components to register interest in Saving/Loading
 * of general application preferences/settings.
 *
 * @author Paul Smith &lt;psmith@apache.org&gt;
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 */
public final class SettingsManager {
    private static final Logger logger = LogManager.getLogger(SettingsManager.class);

    private static final String GLOBAL_SETTINGS_FILE_NAME = "chainsaw.global.properties";

    private record SettingsFile(Settings config, File destination) {
        static SettingsFile load(File file, String defaults) {
            var config = new Settings();
            try (var in = file.exists()
                    ? java.nio.file.Files.newInputStream(file.toPath())
                    : SettingsManager.class.getResourceAsStream(defaults)) {
                config.load(in);
                return new SettingsFile(config, file);
            } catch (java.io.IOException | IllegalArgumentException ex) {
                logger.error("Unable to load settings from {}", file, ex);
                return new SettingsFile(new Settings(), null);
            }
        }

        void save() {
            if (destination == null) return;
            try {
                config.save(destination.toPath());
            } catch (java.io.IOException ex) {
                logger.error("Unable to save settings to {}", destination, ex);
            }
        }
    }

    private final SettingsFile global;
    private final Map<String, SettingsFile> tabSettings = new HashMap<>();

    public SettingsManager() {
        File settingsDir = getSettingsDirectory();
        if (!settingsDir.exists()) {
            settingsDir.mkdir();
        }
        global = SettingsFile.load(new File(settingsDir, GLOBAL_SETTINGS_FILE_NAME), "default.properties");
    }

    private SettingsManager(SettingsFile global) {
        this.global = global;
    }

    public SettingsManager forWindow() {
        return new SettingsManager(global);
    }

    public Settings getGlobalConfiguration() {
        return global.config();
    }

    public Settings getCombinedTabSettings(String identifier) {
        return getTabSettings(identifier).over(getGlobalConfiguration());
    }

    private static SettingsFile loadTab(String identifier) {
        String name = identifier;
        if (name.contains("/") || name.contains("\\") || name.contains(":")) {
            name = "source-" + UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        }
        File file = getSettingsDirectory()
                .toPath()
                .resolve(name + "-tab.properties")
                .toFile();
        return SettingsFile.load(file, "logpanel.properties");
    }

    public Settings getTabSettings(String identifier) {
        return tabSettings.computeIfAbsent(identifier, SettingsManager::loadTab).config();
    }

    public static File getSettingsDirectory() {
        return new File(System.getProperty("user.home"), ".chainsaw");
    }

    public void saveGlobalSettings() {
        global.save();
    }

    public void releaseTab(String identifier) {
        var settings = tabSettings.remove(identifier);
        if (settings != null) settings.save();
    }

    public void saveAllSettings() {
        logger.info("Saving all settings");
        saveGlobalSettings();
        tabSettings.values().forEach(SettingsFile::save);
    }
}

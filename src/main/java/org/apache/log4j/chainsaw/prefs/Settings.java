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

import java.awt.Color;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class Settings {
    private static final String HEADER = "Chainsaw settings v1";
    private boolean legacyFile;
    private final Properties values = new Properties();
    private final PropertyChangeSupport changes = new PropertyChangeSupport(this);

    void load(InputStream in) throws IOException {
        String text = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        if (text.startsWith("#" + HEADER)) {
            values.load(new StringReader(text));
            return;
        }
        // Older files allow repeated keys and a backslash before a literal comma.
        var legacy = new Properties() {
            @Override
            public synchronized Object put(Object key, Object value) {
                return super.put(key, containsKey(key) ? get(key) + "," + value : value);
            }
        };
        legacy.load(new StringReader(text.replace("\\,", "\\\\,")));
        for (String key : legacy.stringPropertyNames()) {
            String value = legacy.getProperty(key);
            if (!key.equals("defaultColumnNames") && !key.equals("logpanel.hiddenLoggers")) {
                value = String.join(",", decodeList(value));
            }
            values.setProperty(key, value);
        }
        legacyFile = true;
    }

    void save(Path file) throws IOException {
        var temp = Files.createTempFile(file.getParent(), "settings-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) {
                values.store(out, HEADER);
            }
            if (legacyFile && Files.exists(file)) {
                Path backup = file.resolveSibling(file.getFileName() + ".bak");
                if (!Files.exists(backup)) Files.copy(file, backup);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            legacyFile = false;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    Settings over(Settings defaults) {
        var merged = new Settings();
        merged.values.putAll(defaults.values);
        merged.values.putAll(values);
        return merged;
    }

    public void addEventListener(PropertyChangeListener listener) {
        changes.addPropertyChangeListener(listener);
    }

    public void removeEventListener(PropertyChangeListener listener) {
        changes.removePropertyChangeListener(listener);
    }

    public int listenerCount() {
        return changes.getPropertyChangeListeners().length;
    }

    public boolean containsKey(String key) {
        return values.containsKey(key);
    }

    public void clearProperty(String key) {
        values.remove(key);
    }

    private static String encode(Object value) {
        if (value instanceof Color color) return String.format("#%06x", color.getRGB() & 0xffffff);
        if (value instanceof Enum<?> option) return option.name();
        if (value instanceof Collection<?> items)
            return String.join(
                    ",",
                    items.stream()
                            .map(item -> item.toString().replace("\\", "\\\\").replace(",", "\\,"))
                            .toList());
        return value.toString();
    }

    public void setProperty(String key, Object value) {
        if (value == null) {
            clearProperty(key);
            return;
        }
        var old = values.setProperty(key, encode(value));
        changes.firePropertyChange(key, old, value);
    }

    public String[] getStringArray(String key) {
        return decodeList(values.getProperty(key, ""));
    }

    private static String[] decodeList(String text) {
        if (text.isEmpty()) return new String[0];
        var result = new ArrayList<String>();
        var item = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ',') {
                result.add(item.toString());
                item.setLength(0);
            } else if (c == '\\' && i + 1 < text.length() && ",\\".indexOf(text.charAt(i + 1)) >= 0)
                item.append(text.charAt(++i));
            else item.append(c);
        }
        result.add(item.toString());
        return result.toArray(String[]::new);
    }

    public List<String> getList(String key, List<String> fallback) {
        return containsKey(key) ? List.of(getStringArray(key)) : fallback;
    }

    public String getString(String key) {
        return getString(key, null);
    }

    public String getString(String key, String fallback) {
        return values.getProperty(key, fallback);
    }

    public boolean getBoolean(String key) {
        return getBoolean(key, false);
    }

    public boolean getBoolean(String key, boolean fallback) {
        return switch (values.getProperty(key, "").toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> fallback;
        };
    }

    public int getInt(String key) {
        return getInt(key, 0);
    }

    public int getInt(String key, int fallback) {
        if (!containsKey(key)) return fallback;
        try {
            return Integer.parseInt(getString(key));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public Color getColor(String key, Color fallback) {
        String text = getString(key);
        if (text == null) return fallback;
        try {
            return Color.decode(text);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public <T extends Enum<T>> T getEnum(String key, T fallback) {
        String text = getString(key);
        if (text == null) return fallback;
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), text);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}

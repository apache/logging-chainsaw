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

import com.owlike.genson.Genson;
import java.awt.*;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.prefs.LoadSettingsEvent;
import org.apache.log4j.chainsaw.prefs.SaveSettingsEvent;
import org.apache.log4j.chainsaw.prefs.SettingsListener;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The only reason this class is needed is because
 * of a stupid 'issue' with the JTabbedPane.
 * <p>
 * If the currently selected tab is the first tab,
 * and we insert a new tab at the front, then as
 * far as the JTabbedPane is concerned, NO STATE has
 * changed, as the currently selected tab index is still
 * the same (even though the TAB is different - go figure)
 * and therefore no ChangeEvent is generated and sent
 * to listeners.  Thanks very much Sun!
 * <p>
 * For more information on the issue:
 * http://developer.java.sun.com/developer/bugParade/bugs/4253819.html
 *
 * @author Paul Smith &lt;psmith@apache.org&gt;
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 */
public class ChainsawTabbedPane extends JTabbedPane implements SettingsListener {
    private static Logger logger = LogManager.getLogger(ChainsawTabbedPane.class);
    public SavableTabSetting tabSetting;
    public static final String WELCOME_TAB = "Start";

    private java.util.function.Consumer<LogPanel> closeHandler;

    public void onClose(java.util.function.Consumer<LogPanel> handler) {
        closeHandler = handler;
        addChangeListener(e -> {
            int index = getSelectedIndex();
            if (index >= 0 && getSelectedComponent() instanceof LogPanel && getIconAt(index) != null) {
                setIconAt(index, null);
            }
        });
    }

    @Override
    public void setIconAt(int index, Icon icon) {
        super.setIconAt(index, icon);
        if (getTabComponentAt(index) instanceof JPanel header && header.getComponent(0) instanceof JLabel label) {
            label.setIcon(icon);
        }
    }

    @Override
    public void insertTab(String title, Icon icon, Component component, String tip, int index) {
        super.insertTab(title, icon, component, tip, index);
        if (!(component instanceof LogPanel panel) || closeHandler == null) return;
        var header = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEADING, 3, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 4));
        var label = new JLabel(title, icon, JLabel.LEADING);
        header.add(label);
        var close = new JButton("×");
        close.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        close.setContentAreaFilled(false);
        close.setToolTipText("Close " + title);
        close.getAccessibleContext().setAccessibleName(close.getToolTipText());
        close.addActionListener(e -> closeHandler.accept(panel));
        header.add(close);
        setTabComponentAt(index, header);
        panel.onCloseWindow(() -> closeHandler.accept(panel));
    }

    /**
     * Returns true if this TabbedPane has an instance of the WelcomePanel
     * in it
     *
     * @return true/false
     */
    public boolean containsWelcomePanel() {
        return indexOfTab(WELCOME_TAB) > -1;
    }

    /**
     * Our custom implementation of inserting a new tab,
     * this method ALWAYS inserts it at the front because
     * we get an ArrayIndexOutOfBoundsException otherwise
     * under some JDK implementations.
     * <p>
     * This method also causes a fireStateChange() to be
     * called so that listeners get notified of the event.
     * See the class level comments for the reason why...
     *
     * @param name
     * @param component
     */
    public void addANewTab(String name, JComponent component, Icon icon, boolean switchToTab) {
        insertTab(name, icon, component, null, getTabCount());

        super.fireStateChanged();
        if (!"chainsaw-log".equals(name) && switchToTab) {
            EventQueue.invokeLater(() -> {
                if (indexOfComponent(component) >= 0) setSelectedComponent(component);
            });
        }
    }

    public void setSelectedTab(int index) {
        if (getTabCount() >= index) {
            setSelectedIndex(index);
        }

        getSelectedComponent().setVisible(true);
        getSelectedComponent().validate();
        super.fireStateChanged();
    }

    public void addANewTab(String name, JComponent component, Icon icon, String tooltip) {
        insertTab(name, icon, component, tooltip, getTabCount());
        super.fireStateChanged();
    }

    public void remove(Component component) {
        super.remove(component);
        super.fireStateChanged();
    }

    /** Saves visibility of the welcome and internal log tabs. */
    public void saveSettings(SaveSettingsEvent event) {
        File file = new File(SettingsManager.getSettingsDirectory(), "tab-settings.json");

        int count = super.getTabCount();
        String title;

        SavableTabSetting setting = new SavableTabSetting();
        for (int i = 0; i < count; i++) {
            title = super.getTitleAt(i);
            switch (title) {
                case WELCOME_TAB:
                    setting.setWelcome(true);
                    break;
                case "chainsaw-log":
                    setting.setChainsawLog(true);
                    break;
            }
        }

        Genson genson = new Genson();
        String serialize = genson.serialize(setting);

        try (FileWriter writer = new FileWriter(file)) {
            writer.write(serialize);
        } catch (Exception e) {
            logger.error("Could not write to tab-settings.json", e);
            try {
                Files.deleteIfExists(file.toPath());
            } catch (IOException ex) {
                logger.error("Could not clean up file tab-settings.json", ex);
            }
        }
    }

    /** Shows both tabs by default when no settings exist. */
    public void loadSettings(LoadSettingsEvent event) {
        File file = new File(SettingsManager.getSettingsDirectory(), "tab-settings.json");
        Genson genson = new Genson();

        try {
            if (file.exists()) {
                String json = Files.readAllLines(file.toPath()).get(0);
                tabSetting = genson.deserialize(json, SavableTabSetting.class);
            } else {
                tabSetting = new SavableTabSetting();
                tabSetting.setWelcome(true);
                tabSetting.setChainsawLog(true);
            }
        } catch (Exception e) {
            logger.error("Could not read from tab-settings.json", e);
            try {
                Files.deleteIfExists(file.toPath());
            } catch (IOException ex) {
                logger.error("Could not clean up file tab-settings.json", ex);
            }
        }
    }
}

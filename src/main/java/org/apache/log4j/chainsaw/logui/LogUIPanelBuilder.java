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
package org.apache.log4j.chainsaw.logui;

import java.awt.*;
import java.beans.PropertyChangeListener;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.*;
import org.apache.log4j.chainsaw.ApplicationPreferenceModel;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.ChainsawStatusBar;
import org.apache.log4j.chainsaw.ChainsawToolBarAndMenus;
import org.apache.log4j.chainsaw.color.RuleColorizer;
import org.apache.log4j.chainsaw.components.elements.TabIconHandler;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.components.tabbedpane.ChainsawTabbedPane;
import org.apache.log4j.chainsaw.file.StartPanel;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class LogUIPanelBuilder {
    private static Logger logger = LogManager.getLogger(LogUIPanelBuilder.class);
    private final ApplicationPreferenceModel applicationPreferenceModel;

    ChainsawTabbedPane tabbedPane;
    List<LogPanel> identifierPanels;
    final ExpressionTabs expressionTabs = new ExpressionTabs();
    ChainsawToolBarAndMenus chainsawToolBarAndMenus;
    private Map<String, Component> panelMap;

    private SettingsManager settingsManager;
    private ChainsawStatusBar chainsawStatusBar;

    private Map<String, RuleColorizer> allColorizers = new HashMap<>();
    private RuleColorizer globalRuleColorizer = new RuleColorizer();

    public LogUIPanelBuilder(
            ChainsawTabbedPane tabbedPane,
            List<LogPanel> identifierPanels,
            ChainsawToolBarAndMenus chainsawToolBarAndMenus,
            Map<String, Component> panelMap,
            SettingsManager settingsManager,
            ApplicationPreferenceModel applicationPreferenceModel,
            ChainsawStatusBar chainsawStatusBar) {
        this.tabbedPane = tabbedPane;
        this.identifierPanels = identifierPanels;
        this.chainsawToolBarAndMenus = chainsawToolBarAndMenus;
        this.panelMap = panelMap;
        this.settingsManager = settingsManager;
        this.chainsawStatusBar = chainsawStatusBar;
        this.applicationPreferenceModel = applicationPreferenceModel;

        RuleColorizer colorizer = new RuleColorizer();
        allColorizers.put(ChainsawConstants.DEFAULT_COLOR_RULE_NAME, colorizer);
    }

    void release(LogPanel panel) {
        identifierPanels.remove(panel);
        expressionTabs.remove(panel);
        allColorizers.remove(panel.getIdentifier());
        panel.release();
        settingsManager.releaseTab(panel.getIdentifier());
    }

    private int contextNumber;

    private List<org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent> sourceHistory() {
        var history = new java.util.ArrayList<org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent>();
        for (LogPanel source : identifierPanels) {
            for (var row : source.snapshotEvents()) history.add(row.getLoggingEvent());
        }
        return history;
    }

    LogPanel matchingTab(String title, org.apache.log4j.rule.Rule rule) {
        var history = sourceHistory();
        LogPanel tab = buildLogPanel(true, title, null);
        expressionTabs.add(rule, tab, history);
        EventQueue.invokeLater(() -> {
            if (tabbedPane.indexOfComponent(tab) >= 0) tabbedPane.setSelectedComponent(tab);
        });
        return tab;
    }

    LogPanel buildLogPanel(boolean customExpression, final String ident, final TextLogSource input)
            throws IllegalArgumentException {
        final LogPanel thisPanel = new LogPanel(
                settingsManager,
                applicationPreferenceModel,
                chainsawStatusBar,
                ident,
                allColorizers,
                globalRuleColorizer);

        thisPanel.setContextFilter((field, value) -> {
            String name;
            do {
                name = "Request " + ++contextNumber;
            } while (panelMap.containsKey(name));
            var request = matchingTab(name, field.exact(value));
            request.showTimeline(field, value, () -> expressionTabs.showAll(request, sourceHistory()));
        });
        if (!customExpression) {
            identifierPanels.add(thisPanel);
            thisPanel.setBatchListener(expressionTabs);
            if (input != null) {
                thisPanel.setLogSource(input);
            }
        }

        TabIconHandler iconHandler = new TabIconHandler(thisPanel, tabbedPane);
        thisPanel.addEventCountListener(iconHandler);

        PropertyChangeListener toolbarMenuUpdateListener = evt -> chainsawToolBarAndMenus.stateChange();

        thisPanel.addPropertyChangeListener(toolbarMenuUpdateListener);

        thisPanel.addPropertyChangeListener("docked", evt -> {
            LogPanel logPanel = (LogPanel) evt.getSource();

            if (logPanel.isDocked()) {
                panelMap.put(logPanel.getIdentifier(), logPanel);
                tabbedPane.addANewTab(logPanel.getIdentifier(), logPanel, null, true);
                tabbedPane.setSelectedTab(tabbedPane.indexOfTab(logPanel.getIdentifier()));
            } else {
                tabbedPane.remove(logPanel);
            }
        });

        logger.debug("adding logpanel to tabbed pane: {}", ident);

        Component selected = tabbedPane.getSelectedComponent();
        if (input != null && selected instanceof StartPanel) {
            tabbedPane.insertTab(ident, null, thisPanel, null, tabbedPane.getSelectedIndex());
            tabbedPane.setSelectedComponent(thisPanel);
            tabbedPane.remove(selected);
        } else if (input != null && selected instanceof LogPanel) {
            tabbedPane.insertTab(ident, null, thisPanel, null, tabbedPane.getSelectedIndex() + 1);
        } else {
            tabbedPane.add(ident, thisPanel);
        }
        panelMap.put(ident, thisPanel);

        /*
         * Let the new LogPanel receive this batch
         */

        SwingUtilities.invokeLater(() -> {
            if (tabbedPane.indexOfComponent(thisPanel) < 0) return;
            thisPanel.layoutComponents();
        });

        logger.debug("added tab {}", ident);
        return thisPanel;
    }
}

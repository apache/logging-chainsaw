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

import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.tabbedpane.ChainsawTabbedPane;
import org.apache.log4j.chainsaw.file.LayoutPreview;
import org.apache.log4j.chainsaw.source.TextLogSource;

/** Navigate the current docked sources without creating or restarting sources. */
final class SourceBar extends JPanel {
    private final JLabel location = new JLabel();
    private final JMenu sources = new JMenu("Sources");

    SourceBar() {
        super(new BorderLayout(8, 0));
        setVisible(false);
        var menu = new JMenuBar();
        menu.setBorderPainted(false);
        menu.add(sources);
        add(menu, BorderLayout.WEST);
        add(location, BorderLayout.CENTER);
        int modifier = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        sources.setToolTipText("Switch sources (" + KeyEvent.getModifiersExText(modifier) + "+L)");
        sources.getInputMap(WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_L, modifier), "switchSource");
        sources.getActionMap().put("switchSource", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (sources.isEnabled()) sources.doClick(0);
            }
        });
        sources.addChangeListener(e -> {
            if (sources.isSelected()) {
                rebuild();
            }
        });
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) {
                updateTab();
            }
        });
    }

    void showRequest(String description, Runnable clear) {
        location.putClientProperty("html.disable", Boolean.TRUE);
        location.setText(description);
        var button = new JButton("Clear request");
        button.addActionListener(e -> {
            button.setVisible(false);
            location.setText("All sources");
            updateTab();
            clear.run();
        });
        var actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.TRAILING, 6, 0));
        actions.add(new JLabel("~ inferred date or zone"));
        actions.add(button);
        add(actions, BorderLayout.EAST);
        setVisible(true);
        updateTab();
    }

    void showSource(TextLogSource source) {
        location.putClientProperty("html.disable", Boolean.TRUE);
        location.setText(source.getSourceDescription());
        if (source.isLive() && !source.isJournal() && !source.isCombinedKubernetes()) {
            var layout = new JButton("Preview layout…");
            layout.setToolTipText("Preview a sample and apply a layout to new lines in this tab.");
            layout.addActionListener(e -> LayoutPreview.configureLive(this, source));
            add(layout, BorderLayout.EAST);
        }
        location.setToolTipText(location.getText());
        setVisible(true);
        updateTab();
    }

    private void updateTab() {
        var tabs = tabs();
        var panel = SwingUtilities.getAncestorOfClass(LogPanel.class, this);
        int index = tabs == null ? -1 : tabs.indexOfComponent(panel);
        sources.setEnabled(index >= 0);
        if (index >= 0 && isVisible()) {
            tabs.setToolTipTextAt(index, location.getText());
        }
    }

    private ChainsawTabbedPane tabs() {
        return (ChainsawTabbedPane) SwingUtilities.getAncestorOfClass(ChainsawTabbedPane.class, this);
    }

    private void rebuild() {
        sources.removeAll();
        var tabs = tabs();
        if (tabs == null) return;
        for (int i = 0; i < tabs.getTabCount(); i++) {
            var component = tabs.getComponentAt(i);
            if (!(component instanceof LogPanel)) continue;
            var panel = (LogPanel) component;
            if (panel.getLogSource() == null) continue;
            var source = panel.getLogSource();
            String title = tabs.getTitleAt(i);
            String label = source.getSourceDescription();
            if (!label.equals(title) && !label.startsWith(title + " · ")) {
                label = title + "   ·   " + label;
            }
            var item = new JRadioButtonMenuItem();
            item.putClientProperty("html.disable", Boolean.TRUE);
            item.setText(label);
            item.setSelected(tabs.getSelectedComponent() == panel);
            item.addActionListener(e -> {
                int index = tabs.indexOfTab(title);
                if (index >= 0) tabs.setSelectedIndex(index);
            });
            sources.add(item);
        }
    }
}

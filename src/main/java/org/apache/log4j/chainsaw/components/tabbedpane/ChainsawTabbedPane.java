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

import java.awt.*;
import javax.swing.*;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.file.StartPanel;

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
public class ChainsawTabbedPane extends JTabbedPane {
    private java.util.function.Consumer<Component> closeHandler;
    private final JButton plus = new JButton("+");

    public void configureTabs(java.util.function.Consumer<Component> handler, Runnable newTab) {
        closeHandler = handler;
        plus.getAccessibleContext().setAccessibleName("New Tab");
        plus.setToolTipText("New Tab");
        plus.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        plus.setContentAreaFilled(false);
        plus.addActionListener(e -> newTab.run());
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
        if (closeHandler == null) return;
        var header = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEADING, 3, 0));
        header.setOpaque(false);
        // Aqua gives tab headers a fixed height, even with custom controls.
        int padding = "Aqua".equals(UIManager.getLookAndFeel().getID()) ? 0 : 4;
        header.setBorder(BorderFactory.createEmptyBorder(padding, 6, padding, 4));
        var label = new JLabel(title, icon, JLabel.LEADING);
        header.add(label);
        var close = new JButton("×");
        close.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        close.setContentAreaFilled(false);
        close.setToolTipText("Close " + title);
        close.getAccessibleContext().setAccessibleName(close.getToolTipText());
        close.addActionListener(e -> closeHandler.accept(component));
        header.add(close);
        setTabComponentAt(index, header);
        if (component instanceof LogPanel panel) panel.onCloseWindow(() -> closeHandler.accept(panel));
        updateHeaderControls();
    }

    @Override
    public void removeTabAt(int index) {
        super.removeTabAt(index);
        updateHeaderControls();
    }

    private void updateHeaderControls() {
        if (closeHandler == null) return;
        if (getTabCount() <= 2) {
            for (int i = 0; i < getTabCount(); i++) {
                if (getComponentAt(i) instanceof StartPanel && getTabComponentAt(i) instanceof JPanel header) {
                    header.getComponent(1).setVisible(getTabCount() > 1);
                }
            }
        }
        var old = plus.getParent();
        if (getTabCount() == 0) {
            if (old != null) old.remove(plus);
        } else if (getTabComponentAt(getTabCount() - 1) instanceof JPanel last && last != old) {
            last.add(plus);
            revalidate();
        }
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
}

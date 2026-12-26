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
package org.apache.log4j.chainsaw;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.Locale;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeModel;
import org.apache.log4j.chainsaw.osx.OSXIntegration;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * A panel used by the user to modify any application-wide preferences.
 *
 * @author Paul Smith &lt;psmith@apache.org&gt;
 */
public class ApplicationPreferenceModelPanel extends AbstractPreferencePanel {
    private static final Logger logger = LogManager.getLogger(ApplicationPreferenceModelPanel.class);
    private final ApplicationPreferenceModel applicationPreferenceModel;

    private JTextField toolTipDisplayMillis;
    private JTextField cyclicBufferSize;
    private GeneralAllPrefPanel generalAllPrefPanel;
    private VisualsPrefPanel visualsPanel;

    public ApplicationPreferenceModelPanel(
            SettingsManager settingsManager, ApplicationPreferenceModel applicationPreferenceModel) {
        this.applicationPreferenceModel = applicationPreferenceModel;
        initComponents();
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                visualsPanel.restoreTheme();
            }
        });
        getOkButton().addActionListener(e -> {
            visualsPanel.saveTheme();
            settingsManager.saveGlobalSettings();
            hidePanel();
        });

        getCancelButton().addActionListener(e -> {
            visualsPanel.restoreTheme();
            hidePanel();
        });
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.AbstractPreferencePanel#createTreeModel()
     */
    protected TreeModel createTreeModel() {
        final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("Preferences");
        DefaultTreeModel model = new DefaultTreeModel(rootNode);

        generalAllPrefPanel = new GeneralAllPrefPanel();
        DefaultMutableTreeNode general = new DefaultMutableTreeNode(generalAllPrefPanel);

        visualsPanel = new VisualsPrefPanel();
        DefaultMutableTreeNode visuals = new DefaultMutableTreeNode(visualsPanel);

        rootNode.add(general);
        rootNode.add(visuals);

        return model;
    }

    public class VisualsPrefPanel extends BasicPrefPanel {
        private final JRadioButton topPlacement = new JRadioButton(" Top         ");
        private final JRadioButton bottomPlacement = new JRadioButton(" Bottom         ");
        private final JCheckBox statusBar = new JCheckBox(" Show Status bar ");
        private final JCheckBox toolBar = new JCheckBox(" Show Toolbar ");
        private final ButtonGroup lookAndFeelGroup = new ButtonGroup();

        private VisualsPrefPanel() {
            super("Visuals");
            setupComponents();
            setupListeners();
            updateModel();
        }

        /**
         *
         */
        private void setupListeners() {
            topPlacement.addActionListener(e -> applicationPreferenceModel.setTabPlacement(SwingConstants.TOP));
            bottomPlacement.addActionListener(e -> applicationPreferenceModel.setTabPlacement(SwingConstants.BOTTOM));

            statusBar.addActionListener(e -> applicationPreferenceModel.setStatusBarVisible(statusBar.isSelected()));

            toolBar.addActionListener(e -> applicationPreferenceModel.setToolbarVisible(toolBar.isSelected()));

            //            uncommittedPreferenceModel.addPropertyChangeListener(
            //                "tabPlacement",
            //                evt -> {
            //                    int value = (Integer) evt.getNewValue();
            //
            //                    configureTabPlacement(value);
            //                });
            //
            //            uncommittedPreferenceModel.addPropertyChangeListener(
            //                "statusBar",
            //                evt -> statusBar.setSelected(
            //                    (Boolean) evt.getNewValue()));
            //
            //            uncommittedPreferenceModel.addPropertyChangeListener(
            //                "toolbar",
            //                evt -> toolBar.setSelected((Boolean) evt.getNewValue()));
            //
        }

        /**
         *
         */
        private void setupComponents() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));

            JPanel tabPlacementBox = new JPanel();
            tabPlacementBox.setLayout(new BoxLayout(tabPlacementBox, BoxLayout.Y_AXIS));

            tabPlacementBox.setBorder(BorderFactory.createTitledBorder(" Tab Placement "));

            ButtonGroup tabPlacementGroup = new ButtonGroup();

            tabPlacementGroup.add(topPlacement);
            tabPlacementGroup.add(bottomPlacement);

            tabPlacementBox.add(topPlacement);
            tabPlacementBox.add(bottomPlacement);

            /**
             * If we're OSX, we're 'not allowed' to change the tab placement...
             */
            if (OSXIntegration.IS_OSX) {
                tabPlacementBox.setEnabled(false);
                topPlacement.setEnabled(false);
                bottomPlacement.setEnabled(false);
            }

            add(tabPlacementBox);
            add(statusBar);
            add(toolBar);

            JPanel lfPanel = new JPanel(new GridLayout(0, 2));
            lfPanel.setBorder(BorderFactory.createTitledBorder(" Look & Feel "));
            var themes = new LinkedHashMap<String, String>();
            themes.put(FlatLightLaf.class.getName(), "FlatLaf Light");
            themes.put(FlatDarkLaf.class.getName(), "FlatLaf Dark");
            // Nimbus has issues with table colors.
            for (var info : UIManager.getInstalledLookAndFeels()) {
                if (!info.getClassName().toLowerCase(Locale.ENGLISH).contains("nimbus")) {
                    themes.putIfAbsent(info.getClassName(), info.getName());
                }
            }
            try {
                var gtk = Class.forName("com.sun.java.swing.plaf.gtk.GTKLookAndFeel");
                themes.putIfAbsent(gtk.getName(), "GTK+ 2.0");
            } catch (ClassNotFoundException ignored) {
                // GTK is not included in every runtime.
            }
            String system = UIManager.getSystemLookAndFeelClassName();
            themes.putIfAbsent(system, "System");
            themes.forEach((className, label) -> {
                var button = new JRadioButton(label);
                button.setActionCommand(className);
                lookAndFeelGroup.add(button);
                lfPanel.add(button);
            });
            add(lfPanel);
            add(new JLabel("Restart Chainsaw to apply the selected theme."));
        }

        private void saveTheme() {
            var selected = lookAndFeelGroup.getSelection();
            if (selected != null) {
                applicationPreferenceModel.setLookAndFeelClassName(selected.getActionCommand());
            }
        }

        private void restoreTheme() {
            String saved = applicationPreferenceModel.getLookAndFeelClassName();
            if (saved.isBlank()) saved = UIManager.getLookAndFeel().getClass().getName();
            lookAndFeelGroup.clearSelection();
            var buttons = lookAndFeelGroup.getElements();
            while (buttons.hasMoreElements()) {
                var button = buttons.nextElement();
                if (button.getActionCommand().equals(saved)) {
                    button.setSelected(true);
                    break;
                }
            }
        }

        private void configureTabPlacement(int value) {
            switch (value) {
                case SwingConstants.TOP:
                    topPlacement.setSelected(true);

                    break;

                case SwingConstants.BOTTOM:
                    bottomPlacement.setSelected(true);

                    break;

                default:
                    break;
            }
        }

        public void updateModel() {
            statusBar.setSelected(applicationPreferenceModel.isStatusBarVisible());
            toolBar.setSelected(applicationPreferenceModel.isToolbarVisible());
            configureTabPlacement(applicationPreferenceModel.getTabPlacement());
            restoreTheme();
        }
    }

    /**
     * @author psmith
     */
    public class GeneralAllPrefPanel extends BasicPrefPanel {
        private final JCheckBox showSplash = new JCheckBox(" Show Splash screen at startup ");
        private final JSlider responsiveSlider = new JSlider(SwingConstants.HORIZONTAL, 1, 4, 2);
        private final JCheckBox confirmExit = new JCheckBox(" Confirm Exit ");
        Dictionary<Integer, JLabel> sliderLabelMap = new Hashtable<>();

        public GeneralAllPrefPanel() {
            super("General");

            GeneralAllPrefPanel.this.initComponents();
        }

        private void initComponents() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));

            toolTipDisplayMillis = new JTextField(8);
            cyclicBufferSize = new JTextField(8);
            Box p = new Box(BoxLayout.X_AXIS);

            p.add(Box.createHorizontalGlue());

            confirmExit.setToolTipText("If set, you prompt to confirm Chainsaw exit");
            setupInitialValues();
            setupListeners();

            initSliderComponent();
            add(responsiveSlider);

            Box p2 = new Box(BoxLayout.X_AXIS);
            p2.add(confirmExit);
            p2.add(Box.createHorizontalGlue());

            Box p3 = new Box(BoxLayout.X_AXIS);
            p3.add(showSplash);
            p3.add(Box.createHorizontalGlue());

            Box ok4 = new Box(BoxLayout.X_AXIS);
            ok4.add(Box.createHorizontalGlue());

            add(p2);
            add(p3);
            add(ok4);

            JPanel p4 = new JPanel(new FlowLayout(FlowLayout.LEFT));

            p4.add(new JLabel(" ToolTip Display (millis) "));
            p4.add(Box.createHorizontalStrut(5));
            p4.add(toolTipDisplayMillis);
            add(p4);

            JPanel p5 = new JPanel(new FlowLayout(FlowLayout.LEFT));

            p5.add(new JLabel(" Cyclic buffer size "));
            p5.add(Box.createHorizontalStrut(5));
            p5.add(cyclicBufferSize);
            p5.add(Box.createHorizontalStrut(5));
            p5.add(new JLabel(" (effective on restart) "));
            add(p5);
        }

        private void initSliderComponent() {
            responsiveSlider.setToolTipText(
                    "Adjust to set the responsiveness of the app.  How often the view is updated.");
            responsiveSlider.setSnapToTicks(true);
            responsiveSlider.setLabelTable(sliderLabelMap);
            responsiveSlider.setPaintLabels(true);
            responsiveSlider.setPaintTrack(true);

            responsiveSlider.setBorder(BorderFactory.createTitledBorder(" Responsiveness "));
        }

        private void setupListeners() {
            applicationPreferenceModel.addEventListener(evt -> {
                if (evt.getPropertyName().equals(ApplicationPreferenceModel.SHOW_SPLASH)) {
                    boolean value = (Boolean) evt.getNewValue();
                    showSplash.setSelected(value);
                }
            });

            applicationPreferenceModel.addEventListener(evt -> {
                if (evt.getPropertyName().equals(ApplicationPreferenceModel.RESPONSIVENESS)) {
                    int value = (Integer) evt.getNewValue();
                    if (value >= 1000) {
                        int newValue = (value - 750) / 1000;
                        logger.debug("Adjusting old Responsiveness value from {} to {}", value, newValue);
                        value = newValue;
                    }

                    responsiveSlider.setValue(value);
                }
            });

            applicationPreferenceModel.addEventListener(evt -> {
                if (evt.getPropertyName().equals(ApplicationPreferenceModel.TOOL_TIP_DISPLAY_MILLIS)) {
                    toolTipDisplayMillis.setText(evt.getNewValue().toString());
                }
            });

            applicationPreferenceModel.addEventListener(evt -> {
                if (evt.getPropertyName().equals(ApplicationPreferenceModel.CYCLIC_BUFFER_SIZE)) {
                    cyclicBufferSize.setText(evt.getNewValue().toString());
                }
            });

            applicationPreferenceModel.addEventListener(evt -> {
                if (evt.getPropertyName().equals(ApplicationPreferenceModel.CONFIRM_EXIT)) {
                    boolean value = (Boolean) evt.getNewValue();
                    confirmExit.setSelected(value);
                }
            });

            showSplash.addActionListener(e -> applicationPreferenceModel.setShowSplash(showSplash.isSelected()));
            responsiveSlider.getModel().addChangeListener(e -> {
                if (responsiveSlider.getValueIsAdjusting()) {
                    /**
                     * We'll wait until it stops.
                     */
                } else {
                    int value = responsiveSlider.getValue();

                    if (value == 0) {
                        value = 1;
                    }

                    logger.debug("Adjust responsiveness to {}", value);
                    applicationPreferenceModel.setResponsiveness(value);
                }
            });

            confirmExit.addActionListener(e -> applicationPreferenceModel.setConfirmExit(confirmExit.isSelected()));
        }

        private void setupInitialValues() {
            sliderLabelMap.put(1, new JLabel(" Fastest "));
            sliderLabelMap.put(2, new JLabel(" Fast "));
            sliderLabelMap.put(3, new JLabel(" Medium "));
            sliderLabelMap.put(4, new JLabel(" Slow "));

            confirmExit.setSelected(applicationPreferenceModel.isConfirmExit());
            showSplash.setSelected(applicationPreferenceModel.isShowSplash());
            toolTipDisplayMillis.setText(String.valueOf(applicationPreferenceModel.getToolTipDisplayMillis()));
            cyclicBufferSize.setText(String.valueOf(applicationPreferenceModel.getCyclicBufferSize()));
        }
    }
}

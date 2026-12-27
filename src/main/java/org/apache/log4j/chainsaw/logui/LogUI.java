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
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.net.URL;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.EventListenerList;
import org.apache.log4j.chainsaw.*;
import org.apache.log4j.chainsaw.components.about.ChainsawAbout;
import org.apache.log4j.chainsaw.components.logpanel.LogPanel;
import org.apache.log4j.chainsaw.components.tabbedpane.ChainsawTabbedPane;
import org.apache.log4j.chainsaw.components.welcome.WelcomePanel;
import org.apache.log4j.chainsaw.dnd.FileDnDTarget;
import org.apache.log4j.chainsaw.file.StartPanel;
import org.apache.log4j.chainsaw.help.HelpManager;
import org.apache.log4j.chainsaw.icons.ChainsawIcons;
import org.apache.log4j.chainsaw.prefs.MRUFileList;
import org.apache.log4j.chainsaw.prefs.Settings;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.log4j.chainsaw.source.JavaLayout;
import org.apache.log4j.chainsaw.source.TextLogSource;
import org.apache.log4j.rule.ExpressionRule;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The main entry point for Chainsaw, this class represents the first frame
 * that is used to display a Welcome panel, and any other panels that are
 * generated because Logging Events are streamed via a source, or other
 * mechanism.
 * <p>
 * NOTE: Some of Chainsaw's application initialization should be performed prior
 * to activating sources and the logging framework used to perform self-logging.
 * <p>
 * DELAY as much as possible the logging framework initialization process,
 * currently initialized by the creation of a ChainsawAppenderHandler.
 *
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 * @author Paul Smith  &lt;psmith@apache.org&gt;
 */
public class LogUI extends JFrame {
    private static Logger logger = LogManager.getLogger(LogUI.class);
    private Rectangle normalBounds;
    private static final String MAIN_WINDOW_HEIGHT = "main.window.height";
    private static final String MAIN_WINDOW_WIDTH = "main.window.width";
    private static final String MAIN_WINDOW_Y = "main.window.y";
    private static final String MAIN_WINDOW_X = "main.window.x";
    /* Panels / Views */
    private final JFrame preferencesFrame = new JFrame();
    private WelcomePanel welcomePanel;
    private ChainsawTabbedPane tabbedPane;
    private ChainsawAbout aboutBox;
    private final List<LogPanel> identifierPanels = new ArrayList<>();

    private JToolBar toolbar;
    private ChainsawToolBarAndMenus chainsawToolBarAndMenus;
    private ChainsawStatusBar statusBar;
    private ApplicationPreferenceModelPanel applicationPreferenceModelPanel;
    private final Map<String, Component> panelMap = new HashMap<>();
    LogPanel diagnostics;
    private SettingsManager settingsManager;
    private final List<TextLogSource> sources = new ArrayList<>();

    /**
     * Clients can register a ShutdownListener to be notified when the user has
     * requested Chainsaw to exit.
     */
    private final EventListenerList shutdownListenerList = new EventListenerList();

    private final Settings configuration;
    private final MRUFileList recent;

    public MRUFileList recentFiles() {
        return recent;
    }

    private final ChainsawWindows windows;
    private boolean closing;
    private java.beans.PropertyChangeListener helpListener;

    public JMenuItem newWindowItem() {
        return windows.newWindowItem();
    }

    private LogUIPanelBuilder logUIPanelBuilder;
    private final ApplicationPreferenceModel applicationPreferenceModel;

    /**
     * Constructor which builds up all the visual elements of the frame including
     * the Menu bar
     */
    public LogUI(SettingsManager settingsManager) {
        this(settingsManager, new ChainsawWindows(settingsManager, true, () -> true, () -> {}));
    }

    LogUI(SettingsManager settingsManager, ChainsawWindows windows) {
        super("Chainsaw");
        this.windows = windows;

        this.settingsManager = settingsManager;
        this.configuration = settingsManager.getGlobalConfiguration();
        recent = windows.recent;
        applicationPreferenceModel = new ApplicationPreferenceModel(settingsManager.getGlobalConfiguration());

        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);

        setIconImages(ChainsawIcons.APPLICATION_ICONS);
        if (Taskbar.isTaskbarSupported()) {
            Taskbar taskbar = Taskbar.getTaskbar();
            if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                taskbar.setIconImage(ChainsawIcons.APPLICATION_ICONS.getFirst());
            }
        }
    }

    /**
     * Initialises the menu's and toolbars, but does not actually create any of
     * the main panel components.
     */
    private void initGUI() {
        statusBar = new ChainsawStatusBar(this, applicationPreferenceModel);

        setStatusBarVisible(applicationPreferenceModel.isStatusBarVisible());

        chainsawToolBarAndMenus = new ChainsawToolBarAndMenus(this, applicationPreferenceModel);
        setupHelpSystem();
        toolbar = chainsawToolBarAndMenus.getToolbar();
        setJMenuBar(chainsawToolBarAndMenus.getMenubar());

        tabbedPane = new ChainsawTabbedPane();
        tabbedPane.configureTabs(this::closeComponent, this::newTab);

        createDragAndDrop();

        applicationPreferenceModelPanel =
                new ApplicationPreferenceModelPanel(settingsManager, applicationPreferenceModel);

        applicationPreferenceModelPanel.setOkCancelActionListener(e -> preferencesFrame.setVisible(false));

        KeyStroke escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0, false);
        Action closeAction = new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                preferencesFrame.setVisible(false);
            }
        };
        preferencesFrame
                .getRootPane()
                .getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(escape, "ESCAPE");
        preferencesFrame.getRootPane().getActionMap().put("ESCAPE", closeAction);

        logUIPanelBuilder = new LogUIPanelBuilder(
                tabbedPane,
                identifierPanels,
                chainsawToolBarAndMenus,
                panelMap,
                settingsManager,
                applicationPreferenceModel,
                statusBar);
    }

    /**
     * This adds Drag & Drop capability to Chainsaw
     */
    private void createDragAndDrop() {
        FileDnDTarget dnDTarget = new FileDnDTarget(tabbedPane);
        dnDTarget.addDropTargetToComponent(tabbedPane);
        dnDTarget.addPropertyChangeListener("fileList", evt -> {
            List<?> files = (List<?>) evt.getNewValue();
            EventQueue.invokeLater(() -> {
                for (Object file : files) {
                    openLogFile((File) file, true);
                }
            });
        });
    }

    public void openLogFile(File file, boolean follow) {
        openLogFile(file, follow, null);
    }

    public LogPanel openLogFile(File file, boolean follow, JavaLayout layout) {
        if (!file.isFile() || !file.canRead()) {
            JOptionPane.showMessageDialog(this, "Select a readable log file.", "Open log", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        TextLogSource source = new TextLogSource(file.toPath(), follow, this::streamStatus);
        source.setLayout(layout);
        var panel = openTextLog(source, source.isLive() ? "Following " : "Reading ");
        recent.opened(file, source.isLive());
        return panel;
    }

    public void streamSsh(String host, String command) {
        streamSsh(host, command, null);
    }

    public void streamSsh(String host, String command, File identity) {
        streamSsh(host, command, identity, null);
    }

    public void streamSsh(String host, String command, File identity, String bookmark) {
        streamSsh(host, command, identity, bookmark, null);
    }

    public void streamSsh(String host, String command, File identity, String bookmark, JavaLayout layout) {
        if (identity != null && (!identity.isFile() || !identity.canRead())) {
            throw new IllegalArgumentException("Select a readable SSH identity file.");
        }
        java.nio.file.Path key = identity == null ? null : identity.toPath();
        TextLogSource source = bookmark == null
                ? TextLogSource.ssh(host, command, key, this::streamStatus)
                : TextLogSource.journal(host, command, key, this::streamStatus);
        if (bookmark != null) {
            source.setName(bookmark + " · " + source.getName());
        }
        source.setLayout(layout);
        openTextLog(source, "Starting SSH for ");
    }

    private LogPanel openTextLog(TextLogSource source, String action) {
        Component selected = tabbedPane.getSelectedComponent();
        for (var existing : sources) {
            if (!existing.matchesOpenSource(source, selected instanceof StartPanel)) continue;
            // A temporary open must not erase a bookmark chosen for this reader.
            if (source.bookmarkName() != null) existing.setBookmarkName(source.bookmarkName());
            var panel = (LogPanel) panelMap.get(existing.getName());
            if (selected instanceof StartPanel) tabbedPane.remove(selected);
            if (!panel.isDocked()) {
                panel.showUndockedWindow();
                if (!closing && tabbedPane.getTabCount() == 0) newTab();
            } else {
                displayPanel(existing.getName(), true);
                tabbedPane.setSelectedComponent(panel);
            }
            chainsawToolBarAndMenus.stateChange();
            return panel;
        }
        String base = source.getName();
        int suffix = 2;
        while (panelMap.containsKey(source.getName()) || tabbedPane.indexOfTab(source.getName()) >= 0) {
            source.setName(base + " (" + suffix++ + ")");
        }
        if (source.isLive()) {
            Settings settings = settingsManager.getTabSettings(source.getName());
            if (!settings.containsKey("cyclic")) {
                settings.setProperty("cyclic", true);
            }
        }
        var opened = addSource(source);
        tabbedPane.setSelectedComponent(opened);
        EventQueue.invokeLater(() -> {
            if (!sources.contains(source)) return;
            if (tabbedPane.getSelectedComponent() == opened) statusBar.setMessage(action + source.getName());
            source.start();
            chainsawToolBarAndMenus.stateChange();
        });
        return opened;
    }

    public LogPanel openRemoteLog(TextLogSource source) {
        return openTextLog(source, "Opening ");
    }

    public void streamStatus(String message) {
        EventQueue.invokeLater(() -> {
            statusBar.setMessage(message);
            chainsawToolBarAndMenus.stateChange();
        });
    }

    private TextLogSource currentStream() {
        LogPanel panel = getCurrentLogPanel();
        return panel == null ? null : panel.getLogSource();
    }

    public String getStreamStatus() {
        TextLogSource stream = currentStream();
        return stream == null ? "" : stream.getStreamStatus();
    }

    public boolean isReading() {
        TextLogSource stream = currentStream();
        return stream != null && stream.isRunning();
    }

    public boolean canReconnect() {
        TextLogSource stream = currentStream();
        return stream != null && stream.canReconnect();
    }

    public void reconnectSource() {
        TextLogSource stream = currentStream();
        if (stream != null) {
            stream.reconnect();
        }
    }

    public void closeTab(LogPanel panel) {
        if (panel == null || !panelMap.remove(panel.getIdentifier(), panel)) return;
        var source = panel.getLogSource();
        if (source != null) {
            sources.remove(source);
            source.shutdown();
            source.removeChainsawEventBatchListener(panel);
        }
        if (panel == diagnostics) {
            diagnostics = null;
            windows.updateDiagnostics();
        }
        // Removing a hovered component does not always dispatch a mouse exit.
        ToolTipManager.sharedInstance()
                .mouseExited(new MouseEvent(
                        panel, MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, -1, -1, 0, false));
        logUIPanelBuilder.release(panel);
        tabbedPane.remove(panel);
        if (!closing && tabbedPane.getTabCount() == 0) newTab();
        chainsawToolBarAndMenus.stateChange();
    }

    public void stopReading() {
        TextLogSource stream = currentStream();
        if (stream != null) {
            stream.shutdown();
        }
    }

    /**
     * Initialises the Help system and the WelcomePanel
     */
    private void setupHelpSystem() {

        /*
         * Setup a listener on the HelpURL property and automatically change the WelcomePages URL
         * to it.
         */
        helpListener = evt -> {
            if (windows.active() != this) return;
            URL newURL = (URL) evt.getNewValue();

            if (newURL != null) {
                if (welcomePanel == null) welcomePanel = new WelcomePanel(chainsawToolBarAndMenus.startPanel());
                welcomePanel.setURL(newURL);
                ensureWelcomePanelVisible();
            }
        };
        HelpManager.getInstance().addPropertyChangeListener("helpURL", helpListener);
    }

    /**
     * ensure that the Welcome Panel is made visible
     */
    private void ensureWelcomePanelVisible() {
        if (tabbedPane.indexOfComponent(welcomePanel) < 0) tabbedPane.addTab("Help", welcomePanel);

        tabbedPane.setSelectedComponent(welcomePanel);
    }

    /**
     * Given the load event, configures the size/location of the main window etc. etc.
     */
    private void loadSettings() {
        var graphics = getGraphicsConfiguration();
        int x = configuration.getInt(MAIN_WINDOW_X, Integer.MIN_VALUE);
        int y = configuration.getInt(MAIN_WINDOW_Y, Integer.MIN_VALUE);
        for (var screen : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            var candidate = screen.getDefaultConfiguration();
            if (candidate.getBounds().contains(x, y)) {
                graphics = candidate;
                break;
            }
        }
        Rectangle area = graphics.getBounds();
        var insets = Toolkit.getDefaultToolkit().getScreenInsets(graphics);
        area.setBounds(
                area.x + insets.left,
                area.y + insets.top,
                area.width - insets.left - insets.right,
                area.height - insets.top - insets.bottom);
        int width = configuration.getInt(MAIN_WINDOW_WIDTH, -1);
        int height = configuration.getInt(MAIN_WINDOW_HEIGHT, -1);
        if (width <= 0 || height <= 0) {
            width = Math.min(1400, area.width * 9 / 10);
            height = Math.min(900, area.height * 9 / 10);
        }
        width = Math.min(width, area.width);
        height = Math.min(height, area.height);
        if (!graphics.getBounds().contains(x, y)) {
            x = area.x + (area.width - width) / 2;
            y = area.y + (area.height - height) / 2;
        }
        setBounds(
                Math.clamp(x, area.x, area.x + area.width - width),
                Math.clamp(y, area.y, area.y + area.height - height),
                width,
                height);
        normalBounds = getBounds();
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentMoved(java.awt.event.ComponentEvent e) {
                rememberNormalBounds();
            }

            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                rememberNormalBounds();
            }
        });
        if (configuration.getBoolean("main.window.maximized", false)) setExtendedState(MAXIMIZED_BOTH);

        chainsawToolBarAndMenus.stateChange();
    }

    /**
     * Activates itself as a viewer by configuring Size, and location of itself,
     * and configures the default Tabbed Pane elements with the correct layout,
     * table columns, and sets itself viewable.
     */
    public void activateViewer() {
        initGUI();

        JPanel panePanel = new JPanel();
        panePanel.setLayout(new BorderLayout(2, 2));

        getContentPane().setLayout(new BorderLayout());

        tabbedPane.addChangeListener(chainsawToolBarAndMenus);
        tabbedPane.addChangeListener(e -> {
            LogPanel thisLogPanel = getCurrentLogPanel();
            if (thisLogPanel != null) {
                thisLogPanel.updateStatusBar();
            } else if (tabbedPane.getSelectedComponent() instanceof StartPanel picker) {
                EventQueue.invokeLater(() -> {
                    if (tabbedPane.getSelectedComponent() == picker) picker.focusOpen();
                });
            }
        });

        LogUiKeyStrokeCreator.createKeyStrokeRight(tabbedPane);
        LogUiKeyStrokeCreator.createKeyStrokeLeft(tabbedPane);
        LogUiKeyStrokeCreator.createKeyStrokeGotoLine(tabbedPane, this);

        MouseAdapter mouseAdapter = createMouseAdapter();
        tabbedPane.addMouseListener(mouseAdapter);

        panePanel.add(tabbedPane);
        newTab();

        getContentPane().add(toolbar, BorderLayout.NORTH);
        getContentPane().add(statusBar, BorderLayout.SOUTH);

        getContentPane().add(panePanel, BorderLayout.CENTER);

        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent event) {
                windows.close(LogUI.this);
            }

            @Override
            public void windowActivated(WindowEvent event) {
                if (closing || windows.active() == LogUI.this) return;
                windows.activate(LogUI.this);
                chainsawToolBarAndMenus.refreshBookmarks();
            }
        });
        preferencesFrame.setTitle("'Application-wide Preferences");
        preferencesFrame.setIconImage(((ImageIcon) ChainsawIcons.ICON_PREFERENCES).getImage());
        preferencesFrame.getContentPane().add(applicationPreferenceModelPanel);

        preferencesFrame.setSize(750, 520);

        Dimension screenDimension = Toolkit.getDefaultToolkit().getScreenSize();
        preferencesFrame.setLocation(new Point(
                (screenDimension.width / 2) - (preferencesFrame.getSize().width / 2),
                (screenDimension.height / 2) - (preferencesFrame.getSize().height / 2)));

        pack();
        loadSettings();
        var previous = windows.active();
        if (previous != null) {
            var area = previous.getGraphicsConfiguration().getBounds();
            setLocation(
                    Math.min(previous.getX() + 24, area.x + area.width - getWidth()),
                    Math.min(previous.getY() + 24, area.y + area.height - getHeight()));
        }
        windows.activate(this);

        tabbedPane.addMouseListener(createTabPopupListener());

        int tooltipDisplayMillis = configuration.getInt("tooltipDisplayMillis", 4000);
        ToolTipManager.sharedInstance().setDismissDelay(tooltipDisplayMillis);

        boolean showToolbar = configuration.getBoolean("toolbar", true);
        toolbar.setVisible(showToolbar);

        setVisible(true);

        chainsawToolBarAndMenus.stateChange();
    }

    private PopupListener createTabPopupListener() {
        JPopupMenu tabPopup = new JPopupMenu();

        Action hideCurrentTabAction = createHideCurrentTabAction();
        Action hideOtherTabsAction = createHideOtherTabsAction();
        Action showHiddenTabsAction = createShowHiddenTabsAction();

        var close = tabPopup.add("Close Tab");
        close.addActionListener(e -> closeSelectedTab());
        tabPopup.add(hideCurrentTabAction);
        tabPopup.add(hideOtherTabsAction);
        tabPopup.addSeparator();
        tabPopup.add(showHiddenTabsAction);

        return new PopupListener(tabPopup) {
            @Override
            protected void checkPopup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int index = tabbedPane.indexAtLocation(e.getX(), e.getY());
                if (index < 0) return;
                tabbedPane.setSelectedIndex(index);
                close.setEnabled(canCloseSelectedTab());
                hideCurrentTabAction.setEnabled(getCurrentLogPanel() != null);
                super.checkPopup(e);
            }
        };
    }

    public void createCustomExpressionLogPanel(String ident) {
        // collect events matching the rule from all of the tabs
        try {
            logUIPanelBuilder.matchingTab(ident, ExpressionRule.getRule(ident));
        } catch (IllegalArgumentException iae) {
            statusBar.setMessage("Unable to add tab using expression: " + ident + ", reason: " + iae.getMessage());
        }
    }

    public void showChainsawLogs() {
        if (diagnostics == null) {
            String name = "Chainsaw logs";
            int suffix = 2;
            while (panelMap.containsKey(name)) name = "Chainsaw logs (" + suffix++ + ")";
            diagnostics = logUIPanelBuilder.buildLogPanel(false, name, null);
            windows.updateDiagnostics();
        }
        if (!diagnostics.isDocked()) {
            var window = SwingUtilities.getWindowAncestor(diagnostics);
            if (window != null) window.toFront();
            return;
        }
        if (tabbedPane.indexOfComponent(diagnostics) < 0) {
            tabbedPane.addTab(diagnostics.getIdentifier(), diagnostics);
        }
        tabbedPane.setSelectedComponent(diagnostics);
    }

    public void newTab() {
        var picker = chainsawToolBarAndMenus.startPanel();
        tabbedPane.addTab("New Tab", picker);
        tabbedPane.setSelectedComponent(picker);
    }

    public boolean canCloseSelectedTab() {
        return tabbedPane.getSelectedComponent() != null;
    }

    public void closeSelectedTab() {
        if (canCloseSelectedTab()) closeComponent(tabbedPane.getSelectedComponent());
    }

    private void closeComponent(Component tab) {
        if (tabbedPane.getTabCount() == 1 && tabbedPane.getSelectedComponent() == tab) {
            windows.close(this);
            return;
        }
        if (tab instanceof LogPanel panel) {
            closeTab(panel);
        } else if (tabbedPane.indexOfComponent(tab) >= 0) {
            tabbedPane.remove(tab);
            if (!closing && tabbedPane.getTabCount() == 0) newTab();
            chainsawToolBarAndMenus.stateChange();
        }
    }

    public void showAboutBox() {
        if (aboutBox == null) {
            aboutBox = new ChainsawAbout(this);
        } else {
            aboutBox.calculateDimentions();
        }

        aboutBox.setVisible(true);
    }

    void displayPanel(String panelName, boolean display) {
        Component p = panelMap.get(panelName);

        int index = tabbedPane.indexOfTab(panelName);

        if ((index == -1) && display) {
            tabbedPane.addTab(panelName, p);
        }

        if ((index > -1) && !display) {
            tabbedPane.removeTabAt(index);
        }
    }

    public void showApplicationPreferences() {
        preferencesFrame.setVisible(true);
    }

    /**
     * Registers a ShutdownListener with this class so that it can be notified
     * when the user has requested that Chainsaw exit.
     *
     * @param listener the listener to add
     */
    public void addShutdownListener(ShutdownListener listener) {
        shutdownListenerList.add(ShutdownListener.class, listener);
    }

    private void rememberNormalBounds() {
        if (getExtendedState() == NORMAL && getWidth() > 0 && getHeight() > 0) normalBounds = getBounds();
    }

    void saveWindowSettings() {
        rememberNormalBounds();
        if (normalBounds == null) return;
        configuration.setProperty(MAIN_WINDOW_X, normalBounds.x);
        configuration.setProperty(MAIN_WINDOW_Y, normalBounds.y);
        configuration.setProperty(MAIN_WINDOW_WIDTH, normalBounds.width);
        configuration.setProperty(MAIN_WINDOW_HEIGHT, normalBounds.height);
        configuration.setProperty("main.window.maximized", (getExtendedState() & MAXIMIZED_BOTH) == MAXIMIZED_BOTH);
    }

    /**
     * Exits the application, ensuring Settings are saved.
     */
    public boolean exit() {
        return windows.quit();
    }

    void notifyShutdown() {
        for (var listener : shutdownListenerList.getListeners(ShutdownListener.class)) listener.shuttingDown();
    }

    @Override
    public void dispose() {
        if (closing) return;
        closing = true;
        windows.remove(this);
        try {
            saveWindowSettings();
            if (helpListener != null) HelpManager.getInstance().removePropertyChangeListener("helpURL", helpListener);
            applicationPreferenceModel.release();
            if (chainsawToolBarAndMenus != null) chainsawToolBarAndMenus.release();
            for (var component : List.copyOf(panelMap.values())) {
                if (component instanceof LogPanel panel) closeTab(panel);
            }
            preferencesFrame.dispose();
            settingsManager.saveAllSettings();
        } finally {
            super.dispose();
        }
    }

    Map<String, Boolean> getPanels() {
        Map<String, Boolean> result = new HashMap<>();
        Set<Map.Entry<String, Component>> panelSet = panelMap.entrySet();

        for (Map.Entry<String, Component> panel : panelSet) {
            Component component = panel.getValue();
            boolean value = !(component instanceof LogPanel) || ((DockablePanel) panel.getValue()).isDocked();
            result.put(panel.getKey(), value);
        }

        return result;
    }

    /**
     * Returns the currently selected LogPanel, if there is one, otherwise null
     *
     * @return current log panel
     */
    public LogPanel getCurrentLogPanel() {
        Component selectedTab = tabbedPane.getSelectedComponent();
        if (selectedTab instanceof LogPanel) {
            return (LogPanel) selectedTab;
        }

        return null;
    }

    /**
     * @param visible
     */
    private void setStatusBarVisible(final boolean visible) {
        logger.debug("Setting StatusBar to {}", visible);
        SwingUtilities.invokeLater(() -> statusBar.setVisible(visible));
    }

    public boolean isStatusBarVisible() {
        return statusBar.isVisible();
    }

    /**
     * DOCUMENT ME!
     *
     * @return DOCUMENT ME!
     */
    public String getActiveTabName() {
        int index = tabbedPane.getSelectedIndex();

        if (index == -1) {
            return null;
        } else {
            return tabbedPane.getTitleAt(index);
        }
    }

    /**
     * DOCUMENT ME!
     *
     * @return log tree panel visible flag
     */
    public boolean isLogTreePanelVisible() {
        return getCurrentLogPanel() != null && getCurrentLogPanel().isLogTreeVisible();
    }

    public LogPanel addSource(TextLogSource input) {
        sources.add(input);
        return logUIPanelBuilder.buildLogPanel(false, input.getName(), input);
    }

    public List<LogPanel> sourcePanels() {
        return sources.stream()
                .map(source -> (LogPanel) panelMap.get(source.getName()))
                .toList();
    }

    public List<TextLogSource> getSources() {
        return List.copyOf(sources);
    }

    /** @deprecated */
    public ChainsawTabbedPane getTabbedPane() {
        return tabbedPane;
    }

    public ChainsawStatusBar getStatusBar() {
        return statusBar;
    }

    /**
     * We listen for double clicks, and auto-undock currently selected Tab if
     * the mouse event location matches the currently selected tab
     */
    private MouseAdapter createMouseAdapter() {
        return new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                super.mouseClicked(e);

                if ((e.getClickCount() > 1) && ((e.getModifiers() & InputEvent.BUTTON1_MASK) > 0)) {
                    int tabIndex = tabbedPane.getSelectedIndex();

                    if ((tabIndex != -1) && (tabIndex == tabbedPane.getSelectedIndex())) {
                        LogPanel logPanel = getCurrentLogPanel();

                        if (logPanel != null) {
                            logPanel.undock();
                        }
                    }
                }
            }
        };
    }

    private Action createHideCurrentTabAction() {
        return new AbstractAction("Hide (keep reading)") {
            public void actionPerformed(ActionEvent e) {
                var panel = getCurrentLogPanel();
                if (panel == null) return;
                displayPanel(panel.getIdentifier(), false);
                if (!closing && tabbedPane.getTabCount() == 0) newTab();
                chainsawToolBarAndMenus.stateChange();
            }
        };
    }

    private Action createHideOtherTabsAction() {
        return new AbstractAction("Hide Others") {
            public void actionPerformed(ActionEvent e) {
                Component selected = tabbedPane.getSelectedComponent();
                for (int i = tabbedPane.getTabCount() - 1; i >= 0; i--) {
                    Component other = tabbedPane.getComponentAt(i);
                    if (other != selected && other instanceof LogPanel) tabbedPane.removeTabAt(i);
                }
                chainsawToolBarAndMenus.stateChange();
            }
        };
    }

    private Action createShowHiddenTabsAction() {
        return new AbstractAction("Show All Hidden") {
            public void actionPerformed(ActionEvent e) {

                for (Map.Entry<String, Boolean> entry : getPanels().entrySet()) {
                    Boolean docked = entry.getValue();
                    if (Boolean.TRUE.equals(docked)) {
                        String identifier = entry.getKey();
                        int count = tabbedPane.getTabCount();
                        boolean found = false;

                        for (int i = 0; i < count; i++) {
                            String name = tabbedPane.getTitleAt(i);

                            if (name.equals(identifier)) {
                                found = true;
                                break;
                            }
                        }

                        if (!found) {
                            displayPanel(identifier, true);
                            chainsawToolBarAndMenus.stateChange();
                        }
                    }
                }
            }
        };
    }
}

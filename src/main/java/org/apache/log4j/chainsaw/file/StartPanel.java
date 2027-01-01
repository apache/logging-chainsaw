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
package org.apache.log4j.chainsaw.file;

import java.awt.*;
import javax.swing.*;
import org.apache.log4j.chainsaw.icons.ToolbarIcon;
import org.apache.log4j.chainsaw.logui.LogUI;

/** Local history and saved sources. Remote discovery starts only on an explicit action. */
public final class StartPanel extends JScrollPane {
    private final JPanel saved = new JPanel(new GridLayout(0, 1, 0, 4));
    private final JPanel recent = new JPanel(new GridLayout(0, 1, 0, 4));
    private final JButton clear = link("Clear");

    private final LogUI ui;
    private final JournalBookmarksMenu bookmarks;
    private final Runnable recentChanged;
    private final java.beans.PropertyChangeListener bookmarksChanged;
    private final JButton open;

    public StartPanel(LogUI ui, FileMenu files, JournalBookmarksMenu bookmarks) {
        this.ui = ui;
        this.bookmarks = bookmarks;
        recentChanged = () -> showRecent(ui);
        bookmarksChanged = e -> showBookmarks(bookmarks);
        setBorder(null);
        getVerticalScrollBar().setUnitIncrement(24);
        setHorizontalScrollBarPolicy(HORIZONTAL_SCROLLBAR_NEVER);
        var content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));

        var brand = title("Chainsaw", 2f);
        var logo = new ImageIcon(StartPanel.class.getResource("/org/apache/log4j/chainsaw/logo.png"));
        brand.setIcon(new ImageIcon(logo.getImage().getScaledInstance(56, 56, Image.SCALE_SMOOTH)));
        brand.setIconTextGap(12);
        brand.setAlignmentX(CENTER_ALIGNMENT);
        content.add(brand);
        content.add(Box.createVerticalStrut(22));

        var actions = new JPanel(new GridLayout(1, 5, 10, 0));
        open = source("Open file", ToolbarIcon.OPEN, files.getLog4JFileOpenAction());
        actions.add(open);
        actions.add(source("Docker", ToolbarIcon.CONTAINER, files.docker));
        actions.add(source("Kubernetes", ToolbarIcon.KUBERNETES, files.kubernetes));
        actions.add(source("SSH", ToolbarIcon.TERMINAL, files.ssh));
        actions.add(source("This Machine", ToolbarIcon.TERMINAL, files.localhost));
        content.add(actions);
        content.add(Box.createVerticalStrut(6));

        var hint = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 8));
        hint.add(new JLabel("Drop files here to follow new lines"));
        hint.add(new JLabel("·"));
        var snapshot = link("Open snapshot");
        snapshot.addActionListener(files.snapshot);
        snapshot.setToolTipText("Read a file once without following new lines");
        hint.add(snapshot);
        hint.add(new JLabel("·"));
        var investigations = link("Open investigation…");
        investigations.addActionListener(files.investigations);
        investigations.setToolTipText("Review saved sources and filters offline");
        hint.add(investigations);
        content.add(hint);

        var manage = link("Manage bookmarks");
        manage.addActionListener(e -> bookmarks.browse());
        content.add(heading("Bookmarks", manage));
        content.add(saved);
        content.add(Box.createVerticalStrut(14));
        clear.getAccessibleContext().setAccessibleName("Clear recently opened files");
        clear.addActionListener(e -> ui.recentFiles().clear());
        content.add(heading("Recently opened", clear));
        content.add(recent);

        var page = new JPanel(null) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(0, content.getPreferredSize().height + 12);
            }

            @Override
            public void doLayout() {
                int width = Math.min(getWidth(), getFont().getSize() * 58);
                content.setBounds((getWidth() - width) / 2, 12, width, content.getPreferredSize().height);
            }
        };
        page.add(content);
        setViewportView(page);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        bookmarks.addPropertyChangeListener("saved", bookmarksChanged);
        ui.recentFiles().onChange(recentChanged);
        showBookmarks(bookmarks);
        showRecent(ui);
    }

    @Override
    public void removeNotify() {
        bookmarks.removePropertyChangeListener("saved", bookmarksChanged);
        ui.recentFiles().removeChangeListener(recentChanged);
        super.removeNotify();
    }

    public void focusOpen() {
        open.requestFocusInWindow();
    }

    private static Color accent() {
        return UIManager.getColor("Panel.background").getRed() < 128 ? new Color(0x91D6BE) : new Color(0x126650);
    }

    private static JLabel title(String text, float scale) {
        var label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(Font.BOLD, label.getFont().getSize2D() * scale));
        return label;
    }

    private static JPanel heading(String name, JButton action) {
        var line = new JPanel(new BorderLayout());
        line.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
        line.add(title(name, 1.18f), BorderLayout.WEST);
        line.add(action, BorderLayout.EAST);
        return line;
    }

    private static JButton link(String text) {
        var button = new JButton(text);
        button.putClientProperty("JButton.buttonType", "borderless");
        button.setForeground(accent());
        button.setMargin(new Insets(4, 8, 4, 8));
        return button;
    }

    private static JButton source(String name, Icon icon, Action action) {
        var button = new JButton(name, icon);
        button.addActionListener(action);
        button.setToolTipText(action.getValue(Action.NAME).toString());
        button.setFont(button.getFont().deriveFont(Font.BOLD));
        button.setIconTextGap(9);
        button.setMargin(new Insets(15, 6, 15, 6));
        // Aqua paints its own button face, so let it choose the text and icon colour too.
        button.putClientProperty(
                "FlatLaf.style",
                icon == ToolbarIcon.OPEN ? "arc: 14; background: #11684F; foreground: #FFFFFF" : "arc: 14");
        return button;
    }

    private static JButton row(String name, String target, String type) {
        var button = new JButton();
        button.setMargin(new Insets(9, 14, 9, 14));
        button.putClientProperty("FlatLaf.style", "arc: 12");
        button.setToolTipText(target);
        button.getAccessibleContext().setAccessibleName(name);
        button.getAccessibleContext().setAccessibleDescription(type + " " + target);
        button.setLayout(new BorderLayout(8, 0));
        var title = new JLabel();
        title.putClientProperty("html.disable", true);
        title.setText(name);
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        var detail = new JLabel();
        detail.putClientProperty("html.disable", true);
        detail.setText(target);
        detail.setFont(detail.getFont().deriveFont(Font.PLAIN));
        var text = new JPanel(new GridLayout(2, 1, 0, 3));
        text.setOpaque(false);
        text.add(title);
        text.add(detail);
        button.add(text, BorderLayout.CENTER);
        var mode = new JLabel(type);
        mode.setForeground(accent());
        button.add(mode, BorderLayout.EAST);
        button.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent event) {
                button.scrollRectToVisible(new Rectangle(button.getSize()));
            }
        });
        return button;
    }

    private void showBookmarks(JournalBookmarksMenu bookmarks) {
        saved.removeAll();
        for (var entry : bookmarks.saved().stream().limit(4).toList()) {
            var button = row(entry.name, entry.target, entry.type);
            button.setEnabled(entry.available());
            button.addActionListener(e -> bookmarks.open(entry));
            saved.add(button);
        }
        if (saved.getComponentCount() == 0)
            saved.add(new JLabel("Bookmark a file, container or SSH source for quick access."));
        saved.revalidate();
        saved.repaint();
    }

    private void showRecent(LogUI ui) {
        recent.removeAll();
        for (var entry : ui.recentFiles().entries()) {
            var file = entry.file();
            var button = row(file.getName(), file.getAbsolutePath(), entry.follow() ? "Follow" : "Snapshot");
            button.addActionListener(e -> ui.openLogFile(file, entry.follow()));
            recent.add(button);
        }
        clear.setVisible(recent.getComponentCount() > 0);
        if (!clear.isVisible()) recent.add(new JLabel("Files you open will appear here."));
        recent.revalidate();
        recent.repaint();
    }
}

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
import java.io.IOException;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.apache.log4j.chainsaw.file.BookmarkLibrary.Entry;

final class BookmarkPanel extends JPanel {
    final JTextField search = new JTextField();
    final JPanel rows = new JPanel();
    private final JPanel sidebar = new JPanel();
    private final BookmarkLibrary library;
    private final Consumer<Entry> open;
    private final Consumer<Entry> edit;
    private final Runnable changed;
    private List<Entry> entries;
    private final TreeSet<String> folders = new TreeSet<>();
    private String folder;
    private boolean favourites;
    private final JScrollPane scroll = new JScrollPane(rows);
    private final boolean dark = getBackground().getRed() < 128;
    private final Color accent = new Color(dark ? 0x92beff : 0x1759ae);
    private final Color muted = new Color(dark ? 0xb5bfcc : 0x516071);

    BookmarkPanel(BookmarkLibrary library, Consumer<Entry> open, JPopupMenu addMenu, Runnable changed) {
        this(library, open, addMenu, changed, null);
    }

    BookmarkPanel(
            BookmarkLibrary library, Consumer<Entry> open, JPopupMenu addMenu, Runnable changed, Consumer<Entry> edit) {
        super(new BorderLayout(18, 16));
        this.edit = edit;
        this.library = library;
        this.open = open;
        this.changed = changed;
        setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        setPreferredSize(new Dimension(790, 480));
        JPanel header = new JPanel(new BorderLayout(18, 0));
        JLabel title = new JLabel("Bookmarks");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        title.setPreferredSize(new Dimension(164, 38));
        header.add(title, BorderLayout.WEST);
        search.putClientProperty("JTextField.placeholderText", "Search names, hosts and paths");
        search.putClientProperty("JTextField.showClearButton", true);
        search.getAccessibleContext().setAccessibleName("Search bookmarks");
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) {
                render();
            }

            public void removeUpdate(DocumentEvent e) {
                render();
            }

            public void changedUpdate(DocumentEvent e) {
                render();
            }
        });
        header.add(search);
        JButton add = new JButton("+  Add source");
        add.putClientProperty("FlatLaf.style", "background: #2164bc; foreground: #ffffff; font: bold");
        add.addActionListener(e -> addMenu.show(add, 0, add.getHeight()));
        header.add(add, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);
        sidebar.setLayout(new BoxLayout(sidebar, BoxLayout.Y_AXIS));
        var rail = new JScrollPane(sidebar);
        rail.setBorder(null);
        rail.setPreferredSize(new Dimension(164, 0));
        rail.getVerticalScrollBar().setUnitIncrement(24);
        add(rail, BorderLayout.WEST);
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        rows.setBackground(UIManager.getColor("TextField.background"));
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(32);
        add(scroll);
        reload();
    }

    void reload() {
        entries = library.entries();
        folders.clear();
        for (Entry entry : entries) if (!entry.folder.isEmpty()) folders.add(entry.folder);
        if (folder != null && !folders.contains(folder)) folder = null;
        navigate(folder, favourites);
    }

    private void navigate(String selected, boolean onlyStars) {
        folder = selected;
        favourites = onlyStars;
        sidebar.removeAll();
        section("All sources", null, false);
        section("★   Favourites", null, true);
        JLabel label = new JLabel("FOLDERS");
        label.setBorder(BorderFactory.createEmptyBorder(22, 10, 8, 0));
        label.setFont(label.getFont().deriveFont(Font.BOLD, 11f));
        label.setForeground(muted);
        sidebar.add(label);
        for (String name : folders) section(name, name, false);
        if (folders.isEmpty()) {
            var hint = new JLabel("Use … to organise");
            hint.setForeground(muted);
            hint.setBorder(BorderFactory.createEmptyBorder(4, 10, 0, 0));
            sidebar.add(hint);
        }
        sidebar.revalidate();
        sidebar.repaint();
        render();
    }

    private void section(String text, String name, boolean stars) {
        JButton button = plain(text);
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        button.setToolTipText(text);
        if (java.util.Objects.equals(name, folder) && stars == favourites) {
            button.setBackground(new Color(dark ? 0x254466 : 0xd9eaff));
            button.setForeground(accent);
            button.setFont(button.getFont().deriveFont(Font.BOLD));
            button.setContentAreaFilled(true);
        }
        button.addActionListener(e -> navigate(name, stars));
        sidebar.add(button);
    }

    private static JButton plain(String text) {
        var button = new JButton(text);
        button.putClientProperty("html.disable", true);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        button.setContentAreaFilled(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        return button;
    }

    private void render() {
        rows.removeAll();
        for (Entry entry : entries) {
            if ((favourites && !entry.favourite)
                    || (folder != null && !folder.equals(entry.folder))
                    || !entry.matches(search.getText())) continue;
            rows.add(row(entry));
        }
        if (rows.getComponentCount() == 0) {
            String message = entries.isEmpty()
                    ? "Add a file, SSH journal or Docker container to get started."
                    : favourites && search.getText().isBlank()
                            ? "Select ☆ beside a source to add it here."
                            : "No matching sources";
            JLabel empty = new JLabel(message, SwingConstants.CENTER);
            empty.setForeground(muted);
            empty.setMaximumSize(new Dimension(Integer.MAX_VALUE, 110));
            rows.add(empty);
        }
        rows.revalidate();
        rows.repaint();
        scroll.getViewport().setViewPosition(new Point());
    }

    private JPanel row(Entry entry) {
        var row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 76));
        row.setPreferredSize(new Dimension(300, 76));
        row.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(128, 128, 128, 50)));
        JButton launch = plain("");
        launch.setLayout(new BorderLayout(12, 0));
        launch.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 4));
        JLabel badge = new JLabel(entry.type, SwingConstants.CENTER);
        badge.setPreferredSize(new Dimension(66, 32));
        badge.setFont(badge.getFont().deriveFont(Font.BOLD, 12f));
        Color colour = entry.journal != null
                ? new Color(dark ? 0x68debf : 0x007461)
                : entry.file != null ? new Color(dark ? 0xd4acff : 0x7341a6) : accent;
        badge.setForeground(colour);
        badge.setOpaque(true);
        badge.setBackground(new Color(colour.getRed(), colour.getGreen(), colour.getBlue(), 26));
        JPanel icon = new JPanel(new GridBagLayout());
        icon.setOpaque(false);
        icon.add(badge);
        launch.add(icon, BorderLayout.WEST);
        JPanel labels = new JPanel(new GridLayout(2, 1));
        labels.setOpaque(false);
        var name = new JLabel(entry.name);
        name.putClientProperty("html.disable", true);
        name.setFont(name.getFont().deriveFont(Font.BOLD, 15f));
        labels.add(name);
        var target = new JLabel(entry.target);
        target.putClientProperty("html.disable", true);
        target.setForeground(muted);
        labels.add(target);
        launch.add(labels);
        launch.setToolTipText("Open " + entry.name + " · " + entry.target);
        launch.getAccessibleContext().setAccessibleName("Open " + entry.type + " " + entry.name + " " + entry.target);
        boolean available = entry.file != null || entry.journal != null || entry.docker != null;
        launch.setEnabled(available);
        launch.addActionListener(e -> open.accept(entry));
        row.add(launch);
        JPanel tools = new JPanel(new GridBagLayout());
        tools.setOpaque(false);
        JButton star = plain(entry.favourite ? "★" : "☆");
        star.setFont(star.getFont().deriveFont(21f));
        star.setForeground(entry.favourite ? new Color(dark ? 0xffca59 : 0xa76100) : muted);
        star.setToolTipText((entry.favourite ? "Remove from favourites" : "Add to favourites") + " · " + entry.name);
        star.getAccessibleContext().setAccessibleName(star.getToolTipText());
        star.setEnabled(available);
        star.addActionListener(e -> save(entry, entry.folder, !entry.favourite));
        tools.add(star);
        JButton more = plain("…");
        more.setFont(more.getFont().deriveFont(Font.BOLD, 18f));
        more.getAccessibleContext().setAccessibleName("Options for " + entry.name);
        more.setToolTipText(entry.folder.isEmpty() ? "Bookmark options" : "Folder · " + entry.folder);
        more.addActionListener(e -> {
            JPopupMenu menu = new JPopupMenu();
            if (entry.journal != null && edit != null) {
                menu.add("Edit SSH bookmark…").addActionListener(event -> {
                    edit.accept(entry);
                    reload();
                });
            }
            var move = menu.add("Move to folder…");
            move.addActionListener(event -> move(entry));
            move.setEnabled(available);
            menu.add("Remove bookmark…").addActionListener(event -> remove(entry));
            menu.show(more, 0, more.getHeight());
        });
        tools.add(more);
        row.add(tools, BorderLayout.EAST);
        return row;
    }

    private void move(Entry entry) {
        var choices = new JComboBox<>(folders.toArray(new String[0]));
        choices.setEditable(true);
        choices.insertItemAt("", 0);
        choices.setSelectedItem(entry.folder);
        if (JOptionPane.showConfirmDialog(
                        this,
                        new Object[] {"Choose or type a folder. Leave it empty to clear.", choices},
                        "Move " + entry.name,
                        JOptionPane.OK_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE)
                == JOptionPane.OK_OPTION)
            save(entry, choices.getEditor().getItem().toString(), entry.favourite);
    }

    private void remove(Entry entry) {
        if (JOptionPane.showConfirmDialog(
                        this,
                        "Remove " + entry.name + " from Bookmarks?",
                        "Remove bookmark",
                        JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) return;
        save(entry, null, false);
    }

    private void save(Entry entry, String name, boolean star) {
        try {
            if (name == null) library.remove(entry);
            else library.update(entry, name, star);
            reload();
            changed.run();
        } catch (IOException | IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Bookmarks", JOptionPane.WARNING_MESSAGE);
        }
    }
}

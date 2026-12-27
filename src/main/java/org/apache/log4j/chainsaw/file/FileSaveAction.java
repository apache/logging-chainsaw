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
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import javax.swing.*;
import org.apache.log4j.chainsaw.LoggingEventWrapper;
import org.apache.log4j.chainsaw.icons.ChainsawIcons;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Allows the user to specify a particular file to which the current tab's
 * displayed events will be saved.
 *
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 * @author Paul Smith &lt;psmith@apache.org&gt;
 * @author Stephen Pain
 */
class FileSaveAction extends AbstractAction {
    private static final Logger logger = LogManager.getLogger();

    private final LogUI parent;
    private JFileChooser chooser = null;

    /**
     * This action must have a reference to a LogUI
     * in order to retrieve events to save
     */
    public FileSaveAction(LogUI parent) {
        this(parent, null);
    }

    FileSaveAction(LogUI parent, JFileChooser chooser) {
        super("Save displayed events as...");
        this.chooser = chooser;

        putValue(
                Action.ACCELERATOR_KEY,
                KeyStroke.getKeyStroke(
                        KeyEvent.VK_S, Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()));
        putValue(Action.MNEMONIC_KEY, KeyEvent.VK_S);
        putValue(Action.SHORT_DESCRIPTION, "Saves displayed events for the current tab");
        putValue(Action.SMALL_ICON, new ImageIcon(ChainsawIcons.FILE_SAVE_AS));
        this.parent = parent;
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        var panel = parent.getCurrentLogPanel();
        if (panel == null) {
            return;
        }
        if (chooser == null) {
            chooser = new JFileChooser();
            chooser.setDialogTitle("Save displayed events as XML or ZIP");
        }
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) {
            return;
        }
        Path selected = chooser.getSelectedFile().toPath();
        String name = selected.getFileName().toString().toLowerCase(Locale.ROOT);
        Path target = name.endsWith(".zip") || name.endsWith(".xml")
                ? selected
                : selected.resolveSibling(selected.getFileName() + ".xml");
        if (java.nio.file.Files.exists(target)
                && JOptionPane.showConfirmDialog(
                                parent,
                                "Replace " + target + "?",
                                "Save events",
                                JOptionPane.YES_NO_OPTION,
                                JOptionPane.WARNING_MESSAGE)
                        != JOptionPane.YES_OPTION) {
            return;
        }
        List<ChainsawLoggingEvent> events = panel.getFilteredEvents().stream()
                .map(LoggingEventWrapper::getLoggingEvent)
                .collect(Collectors.toList());
        if (events.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "No displayed events to save.");
            return;
        }
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws IOException {
                EventFile.save(target, events);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    logger.warn("Unable to save file", ex.getCause());
                    JOptionPane.showMessageDialog(
                            parent,
                            "Cannot save " + target + ". " + ex.getCause().getMessage(),
                            "Save events",
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }
}

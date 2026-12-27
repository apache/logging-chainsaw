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
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import javax.swing.*;

final class LazyLogWindow extends JDialog {
    final JTextArea text = new JTextArea();
    final JButton first = new JButton("First");
    final JButton last = new JButton("Last");
    private final JButton previous = new JButton("Previous");
    private final JButton next = new JButton("Next");
    private final JTextField page = new JTextField(7);
    private final JLabel total = new JLabel();
    private final JLabel status = new JLabel();
    private final Path path;
    private LazyLog log;
    private long index;
    private SwingWorker<String, Void> reader;

    LazyLogWindow(Frame owner, Path path) {
        super(owner, "Browse · " + path.getFileName(), false);
        this.path = path;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        text.setTabSize(4);
        text.setMargin(new Insets(8, 12, 8, 12));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
        controls.add(first);
        controls.add(previous);
        controls.add(new JLabel("Page"));
        controls.add(page);
        controls.add(total);
        controls.add(next);
        controls.add(last);
        page.setToolTipText("Enter a page number and press Return");
        first.addActionListener(e -> load(0));
        previous.addActionListener(e -> load(index - 1));
        next.addActionListener(e -> load(index + 1));
        last.addActionListener(e -> load(log.pages() - 1));
        page.addActionListener(e -> {
            try {
                long number = Long.parseLong(page.getText().trim());
                if (number >= 1 && number <= log.pages()) {
                    load(number - 1);
                    return;
                }
            } catch (NumberFormatException ignored) {
                // Show the allowed range below.
            }
            status.setText("Enter a page from 1 to " + log.pages() + ".");
            page.selectAll();
        });
        add(controls, BorderLayout.NORTH);
        add(new JScrollPane(text), BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(4, 12, 8, 12));
        add(status, BorderLayout.SOUTH);
        setSize(960, 640);
        setLocationRelativeTo(owner);
        load(0);
    }

    private void load(long target) {
        first.setEnabled(false);
        previous.setEnabled(false);
        next.setEnabled(false);
        last.setEnabled(false);
        page.setEnabled(false);
        status.setText("Reading " + path);
        reader = new SwingWorker<>() {
            private LazyLog source = log;

            @Override
            protected String doInBackground() throws Exception {
                if (source == null) source = new LazyLog(path);
                return source.read(target);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    String content = get();
                    log = source;
                    index = target;
                    text.setText(content);
                    text.setCaretPosition(0);
                    first.setEnabled(index > 0);
                    previous.setEnabled(index > 0);
                    next.setEnabled(index + 1 < log.pages());
                    last.setEnabled(index + 1 < log.pages());
                    page.setText(Long.toString(index + 1));
                    page.setEnabled(true);
                    total.setText("of " + log.pages());
                    status.setText("UTF-8 · Read only · " + path);
                } catch (ExecutionException ex) {
                    status.setText("Cannot read page. " + ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        reader.execute();
    }

    @Override
    public void dispose() {
        if (reader != null) reader.cancel(true);
        super.dispose();
    }
}

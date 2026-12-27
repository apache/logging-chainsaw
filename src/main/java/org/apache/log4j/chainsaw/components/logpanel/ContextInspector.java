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

import java.awt.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ContextField;

/** Resolve only the selected event when the developer opens the inspector. */
final class ContextInspector extends JPanel {
    final JTable table;
    final JButton promote = new JButton("Show column");
    final JButton match = new JButton("Match across sources");

    ContextInspector(
            ChainsawLoggingEvent event, Consumer<ContextField> showColumn, BiConsumer<ContextField, String> filter) {
        super(new BorderLayout(8, 8));
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        var fields = ContextField.fields(event);
        table = new JTable(new AbstractTableModel() {
            public int getRowCount() {
                return fields.size();
            }

            public int getColumnCount() {
                return 3;
            }

            public String getColumnName(int column) {
                return switch (column) {
                    case 0 -> "Origin";
                    case 1 -> "Key";
                    default -> "Value";
                };
            }

            public Object getValueAt(int row, int column) {
                var field = fields.get(row);
                return switch (column) {
                    case 0 -> field.origin(event);
                    case 1 -> field.key() != null ? field.key() : field.column();
                    default -> field.display(event);
                };
            }
        });
        var renderer = new DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", Boolean.TRUE);
        table.setDefaultRenderer(Object.class, renderer);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setPreferredScrollableViewportSize(new Dimension(620, 210));
        table.setRowHeight(Math.max(24, table.getRowHeight()));
        table.getColumnModel().getColumn(2).setPreferredWidth(240);
        table.getAccessibleContext().setAccessibleName("Diagnostic context");
        add(new JScrollPane(table));
        var controls = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        var close = new JButton("Close");
        controls.add(close);
        controls.add(promote);
        controls.add(match);
        add(controls, BorderLayout.SOUTH);
        table.getSelectionModel().addListSelectionListener(e -> {
            boolean selected = table.getSelectedRow() >= 0;
            promote.setEnabled(selected);
            match.setEnabled(selected);
        });
        if (!fields.isEmpty()) table.setRowSelectionInterval(0, 0);
        close.addActionListener(e -> dismiss());
        promote.addActionListener(e -> {
            showColumn.accept(fields.get(table.getSelectedRow()));
            dismiss();
        });
        match.addActionListener(e -> {
            var field = fields.get(table.getSelectedRow());
            dismiss();
            filter.accept(field, field.value(event));
        });
    }

    private void dismiss() {
        if (SwingUtilities.getWindowAncestor(this) instanceof JDialog dialog) dialog.dispose();
    }

    void open(Component parent) {
        var dialog = new JDialog(
                SwingUtilities.getWindowAncestor(parent), "Diagnostic context", Dialog.ModalityType.DOCUMENT_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(this);
        dialog.getRootPane()
                .registerKeyboardAction(e -> dismiss(), KeyStroke.getKeyStroke("ESCAPE"), WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
    }
}

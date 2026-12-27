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
package org.apache.log4j.chainsaw.components.elements.sorttable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.Point;
import java.awt.Rectangle;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import org.apache.log4j.chainsaw.SortTableModel;
import org.apache.log4j.chainsaw.helper.SwingHelper;
import org.junit.Test;

public class JSortTableTest {
    private static class History extends DefaultTableModel implements SortTableModel {
        public void sortColumn(int column, boolean ascending) {}

        public void sort() {}

        public boolean isSortable(int column) {
            return false;
        }

        public boolean isSortEnabled() {
            return false;
        }
    }

    @Test
    public void selectsLastVisibleColumnWhenOptionalColumnsAreHidden() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new History();
            for (String name : new String[] {"TIMESTAMP", "LEVEL", "SERVICE", "LOGGER", "MESSAGE"})
                model.addColumn(name);
            model.addRow(new Object[5]);
            var table = new JSortTable(model);
            table.setCellSelectionEnabled(true);
            table.changeSelection(0, 4, false, false);
            assertEquals(4, table.getSelectedColumn());
        });
    }

    @Test
    public void compactHeadersKeepTheirLabelsAndSortArrowVisible() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var model = new History();
            for (String name : new String[] {"ID", "TIMESTAMP", "MARKER", "LEVEL", "LOGGER", "MESSAGE"})
                model.addColumn(name);
            var table = new JSortTable(model);
            table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            int[] widths = {75, 100, 120, 75, 125, 650};
            for (int i = 0; i < widths.length; i++)
                table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
            var viewport = new JViewport();
            viewport.setView(table);
            table.setSize(1145, 400);
            for (int width : new int[] {461, 581, 721, 1101}) {
                viewport.setSize(width, 200);
                table.doLayout();
                assertHeaderFits(table, 5, "MESSAGE", width);
                assertHeaderFits(table, 2, width < 721 ? "M" : "MARKER", width);
            }
        });
    }

    private static void assertHeaderFits(JSortTable table, int column, String expected, int width) {
        table.setSortedColumnIndex(column);
        var header = table.getTableHeader();
        var cell = header.getHeaderRect(column);
        var name = table.getColumnName(column);
        var label = (JLabel)
                header.getDefaultRenderer().getTableCellRendererComponent(table, name, false, false, -1, column);
        assertEquals(expected, label.getText());
        assertEquals(name, label.getAccessibleContext().getAccessibleName());
        assertEquals(SortHeaderRenderer.ASCENDING, label.getIcon());
        var insets = label.getInsets();
        var area = new Rectangle(cell.x + insets.left, 0, cell.width - insets.left - insets.right, 30);
        var text = new Rectangle();
        var icon = new Rectangle();
        String shown = SwingUtilities.layoutCompoundLabel(
                label,
                label.getFontMetrics(label.getFont()),
                label.getText(),
                label.getIcon(),
                label.getVerticalAlignment(),
                label.getHorizontalAlignment(),
                label.getVerticalTextPosition(),
                label.getHorizontalTextPosition(),
                area,
                icon,
                text,
                label.getIconTextGap());
        assertEquals(expected, shown);
        assertTrue(name + " outside " + width, text.union(icon).getMaxX() <= width);
    }

    @Test
    public void fillsSpareWidthAndPreservesScrollingInSmallWindows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = new JTable(new Object[][] {}, new String[] {"MESSAGE", "LEVEL"});
            table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            table.getColumn("LEVEL").setPreferredWidth(90);
            table.setSize(600, 100);
            JSortTable.layoutMessage(table);
            assertEquals(510, table.getColumn("MESSAGE").getWidth());
            assertEquals(90, table.getColumn("LEVEL").getWidth());
            table.setSize(100, 100);
            JSortTable.layoutMessage(table);
            assertEquals(75, table.getColumn("MESSAGE").getWidth());
        });
    }

    @Test
    public void makesRoomForMessagesWithoutOverwritingPreferredWidths() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var table = new JTable(
                    new Object[][] {}, new String[] {"ID", "TIMESTAMP", "MARKER", "LEVEL", "LOGGER", "MESSAGE"});
            table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            int[] widths = {75, 100, 120, 75, 125, 650};
            for (int i = 0; i < widths.length; i++)
                table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
            var viewport = new JViewport();
            viewport.setView(table);
            table.setSize(989, 400);
            viewport.setSize(461, 200);
            JSortTable.layoutMessage(table);
            assertTrue(table.getCellRect(0, 5, true).x <= 341);
            assertEquals(650, table.getColumn("MESSAGE").getWidth());
            assertEquals(120, table.getColumn("MARKER").getPreferredWidth());
            viewport.setSize(1300, 200);
            table.setSize(1300, 400);
            JSortTable.layoutMessage(table);
            assertEquals(120, table.getColumn("MARKER").getWidth());
            assertEquals(805, table.getColumn("MESSAGE").getWidth());
            table.getColumn("LOGGER").setPreferredWidth(185);
            viewport.setSize(581, 200);
            JSortTable.layoutMessage(table);
            assertEquals(185, table.getColumn("LOGGER").getWidth());
        });
    }

    @Test
    public void macAccessibilityTracksTheViewportAndSelectionAtCapacity() throws Exception {
        org.junit.Assume.assumeTrue(SwingHelper.isMacOSX());
        SwingUtilities.invokeAndWait(() -> {
            var model = new History();
            model.addColumn("MESSAGE");
            model.setRowCount(50000);
            var table = new JSortTable(model);
            model.setValueAt("middle", 25000, 0);
            model.setValueAt("latest", 49999, 0);
            table.setRowHeight(20);
            table.setSize(300, 1000000);
            assertTrue(table.getAccessibleContext().getAccessibleTable().getAccessibleRowCount() <= 100);
            var viewport = new JViewport();
            viewport.setSize(300, 180);
            viewport.setView(table);
            viewport.doLayout();
            var context = table.getAccessibleContext();
            var rows = context.getAccessibleTable();
            assertTrue("native enumeration must stay bounded", rows.getAccessibleRowCount() <= 100);
            assertEquals(rows.getAccessibleRowCount(), context.getAccessibleChildrenCount());
            table.setRowSelectionInterval(49999, 49999);
            viewport.setViewPosition(new Point(0, 25000 * 20));
            var cell = context.getAccessibleComponent().getAccessibleAt(new Point(1, 25000 * 20 + 1));
            int index = cell.getAccessibleContext().getAccessibleIndexInParent();
            assertEquals(
                    "middle",
                    context.getAccessibleChild(index).getAccessibleContext().getAccessibleName());
            int selected = rows.getSelectedAccessibleRows()[0];
            assertTrue(rows.isAccessibleRowSelected(selected));
            assertEquals(
                    "latest",
                    rows.getAccessibleAt(selected, 0).getAccessibleContext().getAccessibleName());
            assertEquals(
                    "latest",
                    context.getAccessibleSelection()
                            .getAccessibleSelection(0)
                            .getAccessibleContext()
                            .getAccessibleName());
            table.scrollRectToVisible(table.getCellRect(49999, 0, true));
            int last = rows.getAccessibleRowCount() - 1;
            assertEquals(
                    "latest",
                    rows.getAccessibleAt(last, 0).getAccessibleContext().getAccessibleName());
            assertNull(rows.getAccessibleAt(last + 1, 0));
            assertEquals(50000, table.getRowCount());
            model.setRowCount(0);
            assertEquals(0, context.getAccessibleChildrenCount());
            assertNull(context.getAccessibleChild(0));
        });
    }

    @Test
    public void shrinksDefaultServiceWidthBesideDetails() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var table = new JTable(
                    new Object[][] {},
                    new String[] {"ID", "TIMESTAMP", "MARKER", "LEVEL", "LOGGER", "SERVICE", "MESSAGE"});
            int[] widths = {75, 100, 120, 75, 125, 245, 650};
            for (int i = 0; i < widths.length; i++)
                table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
            var viewport = new JViewport();
            viewport.setView(table);
            viewport.setSize(690, 400);
            table.setSize(1390, 400);
            JSortTable.layoutMessage(table);
            assertTrue(table.getCellRect(0, 6, true).x <= 450);
            assertEquals(245, table.getColumn("SERVICE").getPreferredWidth());
            table.getColumn("SERVICE").setPreferredWidth(200);
            JSortTable.layoutMessage(table);
            assertEquals(200, table.getColumn("SERVICE").getWidth());
        });
    }
}

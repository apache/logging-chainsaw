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

import com.formdev.flatlaf.FlatLaf;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.stream.IntStream;
import javax.accessibility.Accessible;
import javax.accessibility.AccessibleContext;
import javax.swing.JTable;
import javax.swing.JViewport;
import javax.swing.UIManager;
import javax.swing.event.ListSelectionEvent;
import javax.swing.plaf.ColorUIResource;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import org.apache.log4j.chainsaw.ChainsawColumns;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.SortTableModel;
import org.apache.log4j.chainsaw.components.logpanel.LogPanelPreferenceModel;
import org.apache.log4j.chainsaw.helper.SwingHelper;

/**
 * A Sortable JTable implementation that allows a user to click on a
 * specific Column and have the row information sorted by that column.
 *
 * @author Claude Duguay
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 */
public class JSortTable extends JTable implements MouseListener {
    protected int sortedColumnIndex = -1;
    protected boolean sortedColumnAscending = true;
    private String sortedColumn;
    private int lastSelectedColumn = -1;

    @Override
    public AccessibleContext getAccessibleContext() {
        if (accessibleContext == null && SwingHelper.isMacOSX()) {
            accessibleContext = new AccessibleHistory();
        }
        return super.getAccessibleContext();
    }

    // AppKit can materialise every cell during a single table query. Keep a window around
    // the viewport and include the lead selection even when the user scrolls away.
    private class AccessibleHistory extends AccessibleJTable {
        private static final int PAGE_SIZE = 64;
        private transient Accessible focus;

        AccessibleHistory() {
            JSortTable.this.addComponentListener(new ComponentAdapter() {
                @Override
                public void componentMoved(ComponentEvent event) {
                    if (getRowCount() > PAGE_SIZE) firePropertyChange(ACCESSIBLE_VISIBLE_DATA_PROPERTY, null, null);
                }
            });
        }

        private record Window(int first, int length, int extra) {
            int size() {
                return length + (extra >= 0 ? 1 : 0);
            }

            int row(int index) {
                if (index < 0 || index >= size()) return -1;
                return index == length ? extra : first + index;
            }

            int index(int row) {
                if (row < 0) return -1;
                if (row == extra) return length;
                return row >= first && row < first + length ? row - first : -1;
            }
        }

        private Window window() {
            int count = getRowCount();
            if (count <= PAGE_SIZE) return new Window(0, count, -1);
            var view = getVisibleRect();
            int top = Math.max(0, rowAtPoint(view.getLocation()));
            int bottom = rowAtPoint(new Point(view.x, view.y + view.height - 1));
            int visible = JSortTable.this.getParent() instanceof JViewport ? Math.max(1, bottom - top + 1) : 1;
            int length = Math.min(count, Math.max(PAGE_SIZE, visible + 2));
            int first = Math.clamp(top - (length - visible) / 2, 0, count - length);
            int lead = getSelectionModel().getLeadSelectionIndex();
            int extra = lead >= 0 && lead < count && (lead < first || lead >= first + length) ? lead : -1;
            return new Window(first, length, extra);
        }

        @Override
        public String getAccessibleDescription() {
            String description = super.getAccessibleDescription();
            if (description != null || getRowCount() <= PAGE_SIZE) return description;
            var page = window();
            return "Rows " + (page.first() + 1) + " to " + (page.first() + page.length()) + " of " + getRowCount();
        }

        @Override
        public int getAccessibleRowCount() {
            return window().size();
        }

        @Override
        public int getAccessibleChildrenCount() {
            return getAccessibleRowCount() * getColumnCount();
        }

        @Override
        public Accessible getAccessibleChild(int index) {
            int columns = getColumnCount();
            if (index < 0 || columns == 0) return null;
            int row = window().row(index / columns);
            if (row < 0) return null;
            int column = index % columns;
            if (row == getEditingRow()
                    && column == getEditingColumn()
                    && getEditorComponent() instanceof Accessible editor) {
                return editor;
            }
            return new AccessibleJTableCell(JSortTable.this, row, column, index);
        }

        @Override
        public Accessible getAccessibleAt(Point point) {
            return getAccessibleAt(window().index(rowAtPoint(point)), columnAtPoint(point));
        }

        @Override
        public Accessible getAccessibleAt(int row, int column) {
            if (row < 0 || column < 0 || column >= getColumnCount()) return null;
            return super.getAccessibleAt(row, column);
        }

        @Override
        public int[] getSelectedAccessibleRows() {
            var page = window();
            return IntStream.range(0, page.size())
                    .filter(i -> isRowSelected(page.row(i)))
                    .toArray();
        }

        @Override
        public boolean isAccessibleRowSelected(int row) {
            int actual = window().row(row);
            return actual >= 0 && isRowSelected(actual);
        }

        @Override
        public boolean isAccessibleSelected(int row, int column) {
            int actual = window().row(row);
            return actual >= 0 && isCellSelected(actual, column);
        }

        @Override
        public boolean isAccessibleChildSelected(int index) {
            return index >= 0
                    && getColumnCount() > 0
                    && isAccessibleSelected(index / getColumnCount(), index % getColumnCount());
        }

        @Override
        public int getAccessibleSelectionCount() {
            return getSelectedAccessibleRows().length * getColumnCount();
        }

        @Override
        public Accessible getAccessibleSelection(int index) {
            var selected = getSelectedAccessibleRows();
            int columns = getColumnCount();
            if (index < 0 || index >= selected.length * columns) return null;
            return getAccessibleAt(selected[index / columns], index % columns);
        }

        @Override
        public void addAccessibleSelection(int index) {
            int columns = getColumnCount();
            if (index < 0 || columns == 0) return;
            int row = window().row(index / columns);
            if (row >= 0) changeSelection(row, index % columns, true, false);
        }

        @Override
        public void valueChanged(ListSelectionEvent event) {
            firePropertyChange(ACCESSIBLE_SELECTION_PROPERTY, false, true);
            int row = window().index(getSelectionModel().getLeadSelectionIndex());
            int column = getColumnModel().getSelectionModel().getLeadSelectionIndex();
            Accessible previous = focus;
            focus = getAccessibleAt(row, Math.max(0, column));
            firePropertyChange(ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY, previous, focus);
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        setRowHeight(Math.max(29, getFontMetrics(getFont()).getHeight() + 10));
        if (UIManager.getLookAndFeel() instanceof FlatLaf) {
            boolean dark = FlatLaf.isLafDark();
            setBackground(new ColorUIResource(dark ? 0x1C222C : 0xFFFFFF));
            setForeground(new ColorUIResource(dark ? 0xE2E8F0 : 0x202B3C));
            setSelectionBackground(new ColorUIResource(dark ? 0x9CCBFF : 0x184D94));
            setSelectionForeground(new ColorUIResource(dark ? 0x10243B : 0xFFFFFF));
        }
    }

    public JSortTable(SortTableModel model) {
        super(model);
        initSortHeader();
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return super.getScrollableTracksViewportWidth()
                || (getParent() instanceof JViewport && getParent().getWidth() > getPreferredSize().width);
    }

    @Override
    public void doLayout() {
        if (getAutoResizeMode() != AUTO_RESIZE_OFF
                || (getTableHeader() != null && getTableHeader().getResizingColumn() != null)
                || !layoutMessage(this)) {
            super.doLayout();
        }
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        if (getAutoResizeMode() == AUTO_RESIZE_OFF && !isPreferredSizeSet()) {
            size.width -= Math.max(0, layoutColumns(this, false));
        }
        return size;
    }

    static boolean layoutMessage(JTable table) {
        return layoutColumns(table, true) >= 0;
    }

    // Only compress untouched columns before Message. Keep horizontal scrolling for long messages.
    private static int layoutColumns(JTable table, boolean apply) {
        TableColumnModel columns = table.getColumnModel();
        int before = 0;
        int messageIndex = 0;
        while (messageIndex < columns.getColumnCount()) {
            TableColumn column = columns.getColumn(messageIndex);
            if (ChainsawConstants.MESSAGE_COL_NAME.equalsIgnoreCase(String.valueOf(column.getHeaderValue()))) break;
            before += column.getPreferredWidth();
            messageIndex++;
        }
        if (messageIndex == columns.getColumnCount()) return -1;

        int needed = table.getParent() instanceof JViewport viewport && viewport.getWidth() > 0
                ? Math.max(0, before + 240 - viewport.getWidth())
                : 0;
        int saved = 0;
        int available = table.getWidth();
        for (int i = 0; i < columns.getColumnCount(); i++) {
            if (i == messageIndex) continue;
            TableColumn column = columns.getColumn(i);
            int width = column.getPreferredWidth();
            if (i < messageIndex && saved < needed && column.getResizable()) {
                String name = String.valueOf(column.getHeaderValue());
                if (LogPanelPreferenceModel.hasDefaultWidth(name, width)) {
                    int minimum =
                            switch (name) {
                                case ChainsawConstants.ID_COL_NAME -> 52;
                                case ChainsawConstants.LOG4J_MARKER_COL_NAME -> 42;
                                case ChainsawConstants.LEVEL_COL_NAME -> 65;
                                case ChainsawConstants.LOGGER_COL_NAME -> 80;
                                case "SERVICE" -> 110;
                                default -> width;
                            };
                    int reduction =
                            Math.min(needed - saved, Math.max(0, width - Math.max(minimum, column.getMinWidth())));
                    width -= reduction;
                    saved += reduction;
                }
            }
            if (apply) column.setWidth(width);
            available -= width;
        }
        TableColumn message = columns.getColumn(messageIndex);
        if (apply) message.setWidth(Math.max(available, message.getPreferredWidth()));
        return saved;
    }

    public void changeSelection(int rowIndex, int columnIndex, boolean toggle, boolean extend) {
        // selection of the msg field causes rendering to flash...skip over it
        int colToSelect = columnIndex;
        // CHAINSAW columns are 1-based indexes
        if (columnIndex + 1 == ChainsawColumns.INDEX_MESSAGE_COL_NAME) {
            colToSelect = lastSelectedColumn < columnIndex ? columnIndex + 1 : columnIndex - 1;
            super.changeSelection(rowIndex, colToSelect, toggle, extend);
        } else {
            super.changeSelection(rowIndex, columnIndex, toggle, extend);
        }
        lastSelectedColumn = colToSelect;
    }

    protected void initSortHeader() {
        JTableHeader header = getTableHeader();
        header.setDefaultRenderer(new SortHeaderRenderer());
        header.addMouseListener(this);
    }

    public void markTimeOrder() {
        sortedColumn = ChainsawConstants.TIMESTAMP_COL_NAME;
        sortedColumnAscending = true;
        updateSortedColumn();
    }

    public int getSortedColumnIndex() {
        return sortedColumnIndex;
    }

    public void updateSortedColumn() {
        if (sortedColumn != null) {
            try {
                sortedColumnIndex = columnModel.getColumnIndex(sortedColumn);
                getTableHeader().resizeAndRepaint();
            } catch (IllegalArgumentException ie) { // nothing...column is not in the model
                setSortedColumnIndex(-1);
            }
        }
    }

    public void setSortedColumnIndex(int index) {
        sortedColumnIndex = index;
        if (sortedColumnIndex > -1) {
            SortTableModel model = (SortTableModel) getModel();
            model.sortColumn(sortedColumnIndex, sortedColumnAscending);
        }
        getTableHeader().resizeAndRepaint();
    }

    // Allow synchronous updates if already on the EDT
    private void scrollTo(final int row, final int col) {
        SwingHelper.invokeOnEDT(() -> {
            final int currentRow = getSelectedRow();
            if ((row > -1) && (row < getRowCount())) {
                try {
                    // get the requested row off of the bottom and top of the screen by making the 5 rows around the
                    // requested row visible
                    // if new past current row, scroll to display the 20th row past new selected row
                    scrollRectToVisible(getCellRect(row, col, true));
                    if (row > currentRow) {
                        scrollRectToVisible(getCellRect(row + 5, col, true));
                    }
                    if (row < currentRow) {
                        scrollRectToVisible(getCellRect(row - 5, col, true));
                    }
                    scrollRectToVisible(getCellRect(row, col, true));
                    setRowSelectionInterval(row, row);
                } catch (IllegalArgumentException iae) {
                    // ignore..out of bounds
                }
            }
        });
    }

    public void scrollToRow(int row) {
        scrollTo(row, columnAtPoint(getVisibleRect().getLocation()));
    }

    public boolean isSortedColumnAscending() {
        return sortedColumnAscending;
    }

    public void mouseClicked(MouseEvent event) {

        if (event.getClickCount() < 2 || event.isPopupTrigger()) {
            return;
        } else if (event.getClickCount() > 1 && ((event.getModifiers() & InputEvent.BUTTON2_MASK) > 0)) {
            return;
        }

        TableColumnModel colModel = getColumnModel();
        int index = colModel.getColumnIndexAtX(event.getX());
        int modelIndex = colModel.getColumn(index).getModelIndex();
        SortTableModel model = (SortTableModel) getModel();

        if (model.isSortable(modelIndex)) {
            // toggle ascension, if already sorted
            if (sortedColumnIndex == index) {
                sortedColumnAscending = !sortedColumnAscending;
            }

            sortedColumnIndex = index;
            sortedColumn = colModel.getColumn(index).getHeaderValue().toString();
            model.sortColumn(modelIndex, sortedColumnAscending);
            getTableHeader().resizeAndRepaint();
        }
    }

    public void mousePressed(MouseEvent event) {}

    public void mouseReleased(MouseEvent event) {}

    public void mouseEntered(MouseEvent event) {}

    public void mouseExited(MouseEvent event) {}
}

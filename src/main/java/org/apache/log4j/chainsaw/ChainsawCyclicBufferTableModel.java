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

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.swing.*;
import javax.swing.event.EventListenerList;
import javax.swing.event.TableModelEvent;
import javax.swing.table.AbstractTableModel;
import org.apache.log4j.chainsaw.color.RuleColorizer;
import org.apache.log4j.chainsaw.components.loggernamepanel.LoggerNameListener;
import org.apache.log4j.chainsaw.components.loggernamepanel.LoggerNameModel;
import org.apache.log4j.chainsaw.components.loggernamepanel.LoggerNameModelSupport;
import org.apache.log4j.chainsaw.helper.SwingHelper;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ContextField;
import org.apache.log4j.helpers.Constants;
import org.apache.log4j.rule.Rule;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * A CyclicBuffer implementation of the EventContainer.
 * <p>
 * NOTE:  This implementation prevents duplicate rows from being added to the model.
 *
 * @author Paul Smith &lt;psmith@apache.org&gt;
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 * @author Stephen Pain
 */
public class ChainsawCyclicBufferTableModel extends AbstractTableModel
        implements EventContainer, PropertyChangeListener {

    // cyclic field used internally in this class, but not exposed via the eventcontainer
    private boolean cyclic = true;
    private boolean changingRetention;
    private final int cyclicBufferSize;
    private final long byteLimit;
    private long retainedBytes;
    private long oversizedCount;

    public long getOversizedCount() {
        synchronized (mutex) {
            return oversizedCount;
        }
    }

    // original list of LoggingEventWrapper instances
    private List<LoggingEventWrapper> unfilteredList;
    // filtered list of LoggingEventWrapper instances
    private List<LoggingEventWrapper> filteredList;
    private boolean currentSortAscending;
    private int currentSortColumn;
    private final EventListenerList eventListenerList = new EventListenerList();
    private final java.util.Map<Integer, ContextField> contextColumns = new java.util.HashMap<>();

    public int addContextColumn(ContextField field) {
        int index = columnNames.indexOf(field.column());
        if (index < 0) {
            index = columnNames.size();
            columnNames.add(field.column());
        }
        contextColumns.put(index, field);
        return index;
    }

    boolean isContextColumn(int index) {
        return contextColumns.containsKey(index);
    }

    private final List<String> columnNames = new ArrayList<>(ChainsawColumns.getColumnsNames());
    private boolean sortEnabled = false;
    private boolean visibleEviction;
    private final Logger logger = LogManager.getLogger();

    //  protected final Object syncLock = new Object();
    private final LoggerNameModel loggerNameModelDelegate = new LoggerNameModelSupport();
    private final Object mutex = new Object();

    // because we may be using a cyclic buffer, if an ID is not provided in the property,
    // use and increment this row counter as the ID for each received row
    private int uniqueRow;
    private final Set uniquePropertyKeys = new HashSet();
    private Rule ruleMediator;
    private Rule activeFindRule;
    private final PropertyChangeSupport propertySupport = new PropertyChangeSupport(this);
    private RuleColorizer colorizer;
    private final String tableModelName;

    public ChainsawCyclicBufferTableModel(int cyclicBufferSize, RuleColorizer colorizer, String tableModelName) {
        this(cyclicBufferSize, colorizer, tableModelName, Long.getLong("chainsaw.maxRetainedBytes", 128L << 20));
    }

    ChainsawCyclicBufferTableModel(
            int cyclicBufferSize, RuleColorizer colorizer, String tableModelName, long byteLimit) {
        this.byteLimit = byteLimit > 0 ? byteLimit : 128L << 20;
        this.cyclicBufferSize = cyclicBufferSize;
        this.colorizer = colorizer;
        this.tableModelName = tableModelName;

        unfilteredList = new CyclicBufferList(cyclicBufferSize);
        filteredList = new CyclicBufferList(cyclicBufferSize);
    }

    /* (non-Javadoc)
     * @see java.beans.PropertyChangeListener#propertyChange(java.beans.PropertyChangeEvent)
     */
    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        if (evt.getSource() instanceof Rule) {
            if (evt.getSource() == ruleMediator && evt.getPropertyName().equals("findRule")) {
                if (((RuleMediator) evt.getSource()).isFindRuleRequired()) {
                    // only refilter if find rule is required
                    reFilter();
                }
            } else {
                reFilter();
            }
        }
    }

    @Override
    public List<LoggingEventWrapper> getMatchingEvents(Rule rule) {
        List<LoggingEventWrapper> list = new ArrayList<>();
        List<LoggingEventWrapper> unfilteredCopy;
        synchronized (mutex) {
            unfilteredCopy = new ArrayList<>(unfilteredList);
        }

        for (LoggingEventWrapper loggingEventWrapper : unfilteredCopy) {
            if (rule.evaluate(loggingEventWrapper.getLoggingEvent(), null)) {
                list.add(loggingEventWrapper);
            }
        }

        return list;
    }

    @Override
    public void reFilter() {
        final int previousSize;
        final int newSize;
        synchronized (mutex) {
            // post refilter with newValue of TRUE (filtering is about to begin)
            propertySupport.firePropertyChange("refilter", Boolean.FALSE, Boolean.TRUE);
            previousSize = filteredList.size();
            rebuildVisibleRows();
            newSize = filteredList.size();
        }
        SwingHelper.invokeOnEDT(() -> {
            if (newSize > 0) {
                if (previousSize == newSize) {
                    // same - update all
                    fireTableRowsUpdated(0, newSize - 1);
                } else if (previousSize > newSize) {
                    // less now..update and delete difference
                    fireTableRowsUpdated(0, newSize - 1);
                    // swing bug exposed by variable height rows when calling fireTableRowsDeleted..use
                    // tabledatacchanged
                    fireTableDataChanged();
                } else if (previousSize < newSize) {
                    // more now..update and insert difference
                    if (previousSize > 0) {
                        fireTableRowsUpdated(0, previousSize - 1);
                    }
                    fireTableRowsInserted(Math.max(0, previousSize), newSize - 1);
                }
            } else {
                // no rows to show
                fireTableDataChanged();
            }
            notifyCountListeners();
            // post refilter with newValue of FALSE (filtering is complete)
            SwingHelper.invokeOnEDT(() -> propertySupport.firePropertyChange("refilter", Boolean.TRUE, Boolean.FALSE));
        });
    }

    @Override
    public int locate(Rule rule, int startLocation, boolean searchForward) {
        List<LoggingEventWrapper> filteredListCopy;
        synchronized (mutex) {
            filteredListCopy = new ArrayList<>(filteredList);
        }
        if (searchForward) {
            for (int i = startLocation; i < filteredListCopy.size(); i++) {
                if (rule.evaluate((filteredListCopy.get(i)).getLoggingEvent(), null)) {
                    return i;
                }
            }
            // if there was no match, start at row zero and go to startLocation
            for (int i = 0; i < startLocation; i++) {
                if (rule.evaluate((filteredListCopy.get(i)).getLoggingEvent(), null)) {
                    return i;
                }
            }
        } else {
            for (int i = startLocation; i > -1; i--) {
                if (rule.evaluate((filteredListCopy.get(i)).getLoggingEvent(), null)) {
                    return i;
                }
            }
            // if there was no match, start at row list.size() - 1 and go to startLocation
            for (int i = filteredListCopy.size() - 1; i > startLocation; i--) {
                if (rule.evaluate((filteredListCopy.get(i)).getLoggingEvent(), null)) {
                    return i;
                }
            }
        }

        return -1;
    }

    @Override
    public void removeLoggerNameListener(LoggerNameListener l) {
        loggerNameModelDelegate.removeLoggerNameListener(l);
    }

    @Override
    public boolean addLoggerName(String loggerName) {
        return loggerNameModelDelegate.addLoggerName(loggerName);
    }

    @Override
    public String toString() {
        return "ChainsawCyclicBufferTableModel{name='" + tableModelName + '\'' + '}';
    }

    @Override
    public void reset() {
        loggerNameModelDelegate.reset();
    }

    @Override
    public void addLoggerNameListener(LoggerNameListener l) {
        loggerNameModelDelegate.addLoggerNameListener(l);
    }

    @Override
    public Collection<String> getLoggerNames() {
        return loggerNameModelDelegate.getLoggerNames();
    }

    @Override
    public void addEventCountListener(EventCountListener listener) {
        eventListenerList.add(EventCountListener.class, listener);
    }

    @Override
    public boolean isSortable(int col) {
        return true;
    }

    @Override
    public void notifyCountListeners() {
        EventCountListener[] listeners = eventListenerList.getListeners(EventCountListener.class);

        int filteredListSize;
        int unfilteredListSize;
        synchronized (mutex) {
            filteredListSize = filteredList.size();
            unfilteredListSize = unfilteredList.size();
        }
        for (EventCountListener listener : listeners) {
            listener.eventCountChanged(filteredListSize, unfilteredListSize);
        }
    }

    /**
     * Changes the underlying display rule in use.  If there was
     * a previous Rule defined, this Model removes itself as a listener
     * from the old rule, and adds itself to the new rule (if the new Rule is not Null).
     * <p>
     * In any case, the model ensures the Filtered list is made up to date in a separate thread.
     */
    @Override
    public void setRuleMediator(RuleMediator ruleMediator) {
        if (this.ruleMediator != null) {
            this.ruleMediator.removePropertyChangeListener(this);
        }

        this.ruleMediator = ruleMediator;

        if (this.ruleMediator != null) {
            this.ruleMediator.addPropertyChangeListener(this);
        }
        reFilter();
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#sort()
     */
    @Override
    public void sort() {
        boolean sort;
        final int filteredListSize;
        synchronized (mutex) {
            filteredListSize = filteredList.size();
            sort = (sortEnabled && filteredListSize > 0);
            if (sort) {
                sortVisibleRows();
            }
        }
        if (sort) {
            SwingHelper.invokeOnEDT(() -> fireTableRowsUpdated(0, Math.max(filteredListSize - 1, 0)));
        }
    }

    private boolean timeline;
    private long nextArrival;

    boolean isTimeline() {
        return timeline;
    }

    public void enableTimeline() {
        timeline = true;
        sortColumn(ChainsawColumns.INDEX_TIMESTAMP_COL_NAME - 1, true);
    }

    private static int compareTime(LoggingEventWrapper left, LoggingEventWrapper right) {
        var a = left.getLoggingEvent();
        var b = right.getLoggingEvent();
        boolean missing = a.timeOrigin == ChainsawLoggingEvent.TimeOrigin.RECEIVED;
        int order = Boolean.compare(missing, b.timeOrigin == ChainsawLoggingEvent.TimeOrigin.RECEIVED);
        if (order == 0 && !missing) order = a.m_timestamp.compareTo(b.m_timestamp);
        if (order == 0)
            order = Objects.toString(a.getProperty("SERVICE"), "")
                    .compareTo(Objects.toString(b.getProperty("SERVICE"), ""));
        if (order == 0)
            order = Objects.toString(a.getProperty("SOURCE"), "")
                    .compareTo(Objects.toString(b.getProperty("SOURCE"), ""));
        return order == 0 ? Long.compare(left.timelineArrival, right.timelineArrival) : order;
    }

    private void sortVisibleRows() {
        ContextField field = contextColumns.get(currentSortColumn);
        if (timeline && currentSortColumn == ChainsawColumns.INDEX_TIMESTAMP_COL_NAME - 1) {
            java.util.Comparator<LoggingEventWrapper> order = ChainsawCyclicBufferTableModel::compareTime;
            filteredList.sort(currentSortAscending ? order : order.reversed());
        } else if (field == null) {
            filteredList.sort(
                    new ColumnComparator(getColumnName(currentSortColumn), currentSortColumn, currentSortAscending));
        } else {
            java.util.Comparator<LoggingEventWrapper> order = java.util.Comparator.comparing(
                    row -> field.value(row.getLoggingEvent()),
                    java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));
            filteredList.sort(currentSortAscending ? order : order.reversed());
        }
        LoggingEventWrapper previous = null;
        for (LoggingEventWrapper row : filteredList) {
            row.setDisplayed(true);
            updateEventMillisDelta(row, previous);
            previous = row;
        }
    }

    @Override
    public boolean isSortEnabled() {
        return sortEnabled;
    }

    @Override
    public void sortColumn(int col, boolean ascending) {
        logger.debug("request to sort col={}", col);
        currentSortAscending = ascending;
        currentSortColumn = col;
        synchronized (mutex) {
            if (filteredList instanceof CyclicBufferList) {
                filteredList = new ArrayList<>(filteredList);
            }
            sortEnabled = true;
        }
        sort();
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#clear()
     */
    @Override
    public void clearModel() {
        visibleEviction = false;

        synchronized (mutex) {
            retainedBytes = 0;
            oversizedCount = 0;
            unfilteredList.clear();
            filteredList.clear();
            uniqueRow = 0;
        }

        SwingHelper.invokeOnEDT(this::fireTableDataChanged);

        notifyCountListeners();
        loggerNameModelDelegate.reset();
    }

    @Override
    public List<LoggingEventWrapper> getAllEvents() {
        synchronized (mutex) {
            return new ArrayList<>(unfilteredList);
        }
    }

    @Override
    public List<LoggingEventWrapper> getFilteredEvents() {

        synchronized (mutex) {
            return new ArrayList(filteredList);
        }
    }

    @Override
    public int getRowIndex(LoggingEventWrapper loggingEventWrapper) {
        synchronized (mutex) {
            if (timeline && loggingEventWrapper != null) {
                // Source-local IDs collide. The main and Find views share the event, not its wrapper.
                for (int i = 0; i < filteredList.size(); i++)
                    if (filteredList.get(i).getLoggingEvent() == loggingEventWrapper.getLoggingEvent()) return i;
                return -1;
            }
            return filteredList.indexOf(loggingEventWrapper);
        }
    }

    @Override
    public void removePropertyFromEvents(String propName) {
        // first remove the event from any displayed events, so we can fire row updated event
        List<LoggingEventWrapper> filteredListCopy;
        List<LoggingEventWrapper> unfilteredListCopy;
        synchronized (mutex) {
            filteredListCopy = new ArrayList<>(filteredList);
            unfilteredListCopy = new ArrayList<>(unfilteredList);
        }
        for (int i = 0; i < filteredListCopy.size(); i++) {
            LoggingEventWrapper loggingEventWrapper = filteredListCopy.get(i);
            Object result = loggingEventWrapper.removeProperty(propName);
            if (result != null) {
                fireRowUpdated(i, false);
            }
        }
        // now remove the event from all events
        for (LoggingEventWrapper loggingEventWrapper : unfilteredListCopy) {
            loggingEventWrapper.removeProperty(propName);
        }
    }

    @Override
    public int updateEventsWithFindRule(Rule findRule) {
        activeFindRule = findRule;
        int count = 0;
        List<LoggingEventWrapper> unfilteredListCopy;
        synchronized (mutex) {
            unfilteredListCopy = new ArrayList<>(unfilteredList);
        }
        for (LoggingEventWrapper loggingEventWrapper : unfilteredListCopy) {
            loggingEventWrapper.evaluateSearchRule(findRule);
            // return the count of visible search matches
            if (loggingEventWrapper.isSearchMatch() && loggingEventWrapper.isDisplayed()) {
                count++;
            }
        }
        return count;
    }

    @Override
    public int findColoredRow(int startLocation, boolean searchForward) {
        List<LoggingEventWrapper> filteredListCopy;
        synchronized (mutex) {
            filteredListCopy = new ArrayList<>(filteredList);
        }
        if (searchForward) {
            for (int i = startLocation; i < filteredListCopy.size(); i++) {
                LoggingEventWrapper event = filteredListCopy.get(i);
                if (!event.getColorRuleBackground().equals(ChainsawConstants.COLOR_DEFAULT_BACKGROUND)
                        || !event.getColorRuleForeground().equals(ChainsawConstants.COLOR_DEFAULT_FOREGROUND)) {
                    return i;
                }
            }
            // searching forward, no colorized event was found - now start at row zero and go to startLocation
            for (int i = 0; i < startLocation; i++) {
                LoggingEventWrapper event = filteredListCopy.get(i);
                if (!event.getColorRuleBackground().equals(ChainsawConstants.COLOR_DEFAULT_BACKGROUND)
                        || !event.getColorRuleForeground().equals(ChainsawConstants.COLOR_DEFAULT_FOREGROUND)) {
                    return i;
                }
            }
        } else {
            for (int i = startLocation; i > -1; i--) {
                LoggingEventWrapper event = filteredListCopy.get(i);
                if (!event.getColorRuleBackground().equals(ChainsawConstants.COLOR_DEFAULT_BACKGROUND)
                        || !event.getColorRuleForeground().equals(ChainsawConstants.COLOR_DEFAULT_FOREGROUND)) {
                    return i;
                }
            }
            // searching backward, no colorized event was found - now start at list.size() - 1 and go to startLocation
            for (int i = filteredListCopy.size() - 1; i > startLocation; i--) {
                LoggingEventWrapper event = filteredListCopy.get(i);
                if (!event.getColorRuleBackground().equals(ChainsawConstants.COLOR_DEFAULT_BACKGROUND)
                        || !event.getColorRuleForeground().equals(ChainsawConstants.COLOR_DEFAULT_FOREGROUND)) {
                    return i;
                }
            }
        }

        return -1;
    }

    @Override
    public int getSearchMatchCount() {
        int searchMatchCount = 0;
        synchronized (mutex) {
            for (LoggingEventWrapper wrapper : filteredList) {
                if (wrapper.isSearchMatch() && wrapper.isDisplayed()) {
                    searchMatchCount++;
                }
            }
        }
        return searchMatchCount;
    }

    @Override
    public int getColumnCount() {
        return columnNames.size();
    }

    @Override
    public String getColumnName(int column) {
        return columnNames.get(column);
    }

    @Override
    public LoggingEventWrapper getRow(int row) {
        synchronized (mutex) {
            if (row < filteredList.size() && row > -1) {
                return filteredList.get(row);
            }
        }

        return null;
    }

    @Override
    public int getRowCount() {
        synchronized (mutex) {
            return filteredList.size();
        }
    }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        ChainsawLoggingEvent event = null;

        synchronized (mutex) {
            if (rowIndex < filteredList.size() && rowIndex > -1) {
                event = (filteredList.get(rowIndex)).getLoggingEvent();
            }
        }

        if (event == null) {
            return null;
        }

        switch (columnIndex + 1) {
            case ChainsawColumns.INDEX_ID_COL_NAME:
                Object id = event.getProperty(Constants.LOG4J_ID_KEY);
                return Objects.requireNonNullElse(id, rowIndex);
            case ChainsawColumns.INDEX_LEVEL_COL_NAME:
                return event.m_level;

            case ChainsawColumns.INDEX_LOG4J_MARKER_COL_NAME:
                return event.getProperty(ChainsawConstants.LOG4J_MARKER_COL_NAME);

                /*
                            case ChainsawColumns.INDEX_MILLIS_DELTA_COL_NAME:
                                return event.getProperty(ChainsawConstants.MILLIS_DELTA_COL_NAME_LOWERCASE);

                */
            case ChainsawColumns.INDEX_LOGGER_COL_NAME:
                return event.m_logger;

            case ChainsawColumns.INDEX_TIMESTAMP_COL_NAME:
                return event.m_timestamp;

            case ChainsawColumns.INDEX_MESSAGE_COL_NAME:
                return event.m_message;

                /*
                            case ChainsawColumns.INDEX_NDC_COL_NAME:
                                return event.m_ndc;

                            case ChainsawColumns.INDEX_THREAD_COL_NAME:
                                return event.m_threadName;

                            case ChainsawColumns.INDEX_THROWABLE_COL_NAME:
                                return "IMPLEMENT ME";

                            case ChainsawColumns.INDEX_CLASS_COL_NAME:
                                return info == null ? "" : info.className;

                            case ChainsawColumns.INDEX_FILE_COL_NAME:
                                return info == null ? "" : info.fileName;

                            case ChainsawColumns.INDEX_LINE_COL_NAME:
                                return info == null ? -1 : info.lineNumber;

                            case ChainsawColumns.INDEX_METHOD_COL_NAME:
                                return info == null ? "" : info.methodName;
                */

            default:
                ContextField field = contextColumns.get(columnIndex);
                if (field != null) return field.display(event);
                String column = columnNames.get(columnIndex);
                if ("SERVICE".equals(column)
                        || "SOURCE".equals(column)
                        || "POD".equals(column)
                        || "CONTAINER".equals(column)) {
                    return Objects.requireNonNullElse(event.getProperty(column), "");
                }
                //                if (columnIndex < columnNames.size()) {
                //                    //case may not match..try case sensitive and fall back to case-insensitive
                //                    String result = event.getProperty(columnNames.get(columnIndex).toString());
                //                    if (result == null) {
                //                        String lowerColName =
                // columnNames.get(columnIndex).toString().toLowerCase(Locale.ENGLISH);
                //                        Set<String> entrySet = event.entrySet();
                //                        for (String entry : entrySet) {
                //                            if (entry.equalsIgnoreCase(lowerColName)) {
                //                                result = thisEntry.getValue().toString();
                //                            }
                //                        }
                //                    }
                //                    if (result != null) {
                //                        return result;
                //                    }
                //                }
        }
        return "";
    }

    public boolean isOversized(LoggingEventWrapper row) {
        row.measureRetainedBytes();
        synchronized (mutex) {
            return unfilteredList instanceof CyclicBufferList && row.retainedBytes() > byteLimit;
        }
    }

    public int addRows(List<LoggingEventWrapper> rows) {
        synchronized (mutex) {
            int added = 0;
            // Keep the sorted prefix intact until all expired rows are marked.
            boolean compact = sortEnabled && filteredList instanceof ArrayList;
            try {
                for (LoggingEventWrapper row : rows) {
                    if (addRow(row, compact)) added++;
                }
            } finally {
                if (compact && visibleEviction) {
                    filteredList.removeIf(row -> !row.isDisplayed());
                }
            }
            return added;
        }
    }

    @Override
    public boolean isAddRow(LoggingEventWrapper loggingEventWrapper) {
        synchronized (mutex) {
            return addRow(loggingEventWrapper, false);
        }
    }

    private boolean addRow(LoggingEventWrapper loggingEventWrapper, boolean compact) {
        if (isOversized(loggingEventWrapper)) {
            oversizedCount++;
            return false;
        }
        if (timeline) loggingEventWrapper.timelineArrival = ++nextArrival;
        Object id = loggingEventWrapper.getLoggingEvent().getProperty(Constants.LOG4J_ID_KEY);

        // only set the property if it doesn't already exist
        if (id == null) {
            id = ++uniqueRow;
            loggingEventWrapper.setProperty(Constants.LOG4J_ID_KEY, id.toString());
        }

        loggingEventWrapper.updateColorRuleColors(
                colorizer.getBackgroundColor(loggingEventWrapper.getLoggingEvent()),
                colorizer.getForegroundColor(loggingEventWrapper.getLoggingEvent()));
        Rule findRule = activeFindRule;
        if (findRule != null) {
            loggingEventWrapper.evaluateSearchRule(findRule);
        }

        boolean rowAdded = false;

        while (unfilteredList instanceof CyclicBufferList
                && (unfilteredList.size() == cyclicBufferSize
                        || retainedBytes > byteLimit - loggingEventWrapper.retainedBytes())) {
            LoggingEventWrapper oldest = unfilteredList.remove(0);
            retainedBytes -= oldest.retainedBytes();
            if (oldest.isDisplayed()) {
                visibleEviction = true;
                if (!compact) {
                    for (int i = 0; i < filteredList.size(); i++) {
                        if (filteredList.get(i) == oldest) {
                            filteredList.remove(i);
                            break;
                        }
                    }
                }
                oldest.setDisplayed(false);
            }
        }
        int unfilteredSize = unfilteredList.size();
        LoggingEventWrapper lastLoggingEventWrapper = null;
        if (unfilteredSize > 0) {
            lastLoggingEventWrapper = unfilteredList.get(unfilteredSize - 1);
        }
        retainedBytes += loggingEventWrapper.retainedBytes();
        unfilteredList.add(loggingEventWrapper);
        if ((ruleMediator == null) || (ruleMediator.evaluate(loggingEventWrapper.getLoggingEvent(), null))) {
            loggingEventWrapper.setDisplayed(true);
            updateEventMillisDelta(loggingEventWrapper, lastLoggingEventWrapper);
            filteredList.add(loggingEventWrapper);
            rowAdded = true;
        } else {
            loggingEventWrapper.setDisplayed(false);
        }

        checkForNewColumn(loggingEventWrapper);

        return rowAdded;
    }

    private void updateEventMillisDelta(
            LoggingEventWrapper loggingEventWrapper, LoggingEventWrapper lastLoggingEventWrapper) {
        if (lastLoggingEventWrapper != null) {
            loggingEventWrapper.setPreviousDisplayedEventTimestamp(
                    lastLoggingEventWrapper.getLoggingEvent().m_timestamp);
        } else {
            // delta to same event = 0
            loggingEventWrapper.setPreviousDisplayedEventTimestamp(loggingEventWrapper.getLoggingEvent().m_timestamp);
        }
    }

    private void checkForNewColumn(LoggingEventWrapper loggingEventWrapper) {
        /**
         * Is this a new Property key we haven't seen before?  Remember that now MDC has been merged
         * into the Properties collection
         */
        boolean newColumn = uniquePropertyKeys.addAll(loggingEventWrapper.getPropertyKeySet());

        if (newColumn) {
            /**
             * If so, we should add them as columns and notify listeners.
             */
            for (Object o : loggingEventWrapper.getPropertyKeySet()) {
                String key = o.toString().toUpperCase();

                // add all keys except the 'log4jid' key (columnNames is all-caps)
                if (!columnNames.contains(key) && !(Constants.LOG4J_ID_KEY.equalsIgnoreCase(key))) {
                    columnNames.add(key);
                    logger.debug("Adding col '{}', columnNames={}", key, columnNames);
                    fireNewKeyColumnAdded(new NewKeyEvent(
                            this,
                            columnNames.indexOf(key),
                            key,
                            loggingEventWrapper.getLoggingEvent().getProperty(key)));
                }
            }
        }
    }

    /** A full Swing update that preserves the order of the surviving rows. */
    public static final class RollingUpdate extends TableModelEvent {
        private static final long serialVersionUID = 1L;
        private final int removed;

        private RollingUpdate(ChainsawCyclicBufferTableModel model, int size, int removed) {
            super(model, 0, size - 1);
            this.removed = removed;
        }

        public int removedRows() {
            return removed;
        }
    }

    @Override
    public void fireTableEvent(final int begin, final int end, final int count) {
        SwingHelper.invokeOnEDT(() -> {
            if (visibleEviction) {
                visibleEviction = false;
                if (begin == getRowCount() && begin > 0) {
                    // With unchanged size, every visible append displaced one row from the front.
                    if (!sortEnabled && count > 0 && count < begin) {
                        fireTableChanged(new RollingUpdate(this, begin, count));
                    } else {
                        fireTableRowsUpdated(0, begin - 1);
                    }
                } else {
                    fireTableDataChanged();
                }
            } else if (count > 0) {
                fireTableRowsInserted(begin, end - 1);
            }
        });
    }

    @Override
    public void fireRowUpdated(int row, boolean checkForNewColumns) {
        LoggingEventWrapper loggingEventWrapper = getRow(row);
        if (loggingEventWrapper != null) {
            loggingEventWrapper.updateColorRuleColors(
                    colorizer.getBackgroundColor(loggingEventWrapper.getLoggingEvent()),
                    colorizer.getForegroundColor(loggingEventWrapper.getLoggingEvent()));
            Rule findRule = activeFindRule;
            if (findRule != null) {
                loggingEventWrapper.evaluateSearchRule(findRule);
            }

            fireTableRowsUpdated(row, row);
            if (checkForNewColumns) {
                // row may have had a column added..if so, make sure a column is added
                checkForNewColumn(loggingEventWrapper);
            }
        }
    }

    private void fireNewKeyColumnAdded(NewKeyEvent e) {
        NewKeyListener[] listeners = eventListenerList.getListeners(NewKeyListener.class);

        for (NewKeyListener listener : listeners) {
            listener.newKeyAdded(e);
        }
    }

    @Override
    public int getMaxSize() {
        return cyclicBufferSize;
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#addNewKeyListener(org.apache.log4j.chainsaw.NewKeyListener)
     */
    @Override
    public void addNewKeyListener(NewKeyListener l) {
        eventListenerList.add(NewKeyListener.class, l);
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#removeNewKeyListener(org.apache.log4j.chainsaw.NewKeyListener)
     */
    @Override
    public void removeNewKeyListener(NewKeyListener l) {
        eventListenerList.remove(NewKeyListener.class, l);
    }

    /* (non-Javadoc)
     * @see javax.swing.table.TableModel#isCellEditable(int, int)
     */
    @Override
    public boolean isCellEditable(int rowIndex, int columnIndex) {
        if (getColumnName(columnIndex).equalsIgnoreCase(ChainsawConstants.LOG4J_MARKER_COL_NAME)) {
            return true;
        }

        return columnIndex < columnNames.size() && super.isCellEditable(rowIndex, columnIndex);
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#setCyclic(boolean)
     */
    @Override
    public void setCyclic(final boolean cyclic) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setCyclic(cyclic));
            return;
        }
        if (this.cyclic == cyclic) {
            return;
        }

        final boolean old = this.cyclic;
        this.cyclic = cyclic;
        propertySupport.firePropertyChange("cyclic", old, cyclic);
        if (!changingRetention) changeRetention(cyclic);
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#addPropertyChangeListener(java.beans.PropertyChangeListener)
     */
    @Override
    public void addPropertyChangeListener(PropertyChangeListener l) {
        propertySupport.addPropertyChangeListener(l);
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#addPropertyChangeListener(java.lang.String, java.beans.PropertyChangeListener)
     */
    @Override
    public void addPropertyChangeListener(String propertyName, PropertyChangeListener l) {
        propertySupport.addPropertyChangeListener(propertyName, l);
    }

    /* (non-Javadoc)
     * @see org.apache.log4j.chainsaw.EventContainer#size()
     */
    @Override
    public int size() {
        synchronized (mutex) {
            return unfilteredList.size();
        }
    }

    private void rebuildVisibleRows() {
        filteredList.clear();
        if (ruleMediator == null) {
            LoggingEventWrapper lastEvent = null;
            for (LoggingEventWrapper loggingEventWrapper : unfilteredList) {
                loggingEventWrapper.setDisplayed(true);
                updateEventMillisDelta(loggingEventWrapper, lastEvent);
                filteredList.add(loggingEventWrapper);
                lastEvent = loggingEventWrapper;
            }
        } else {
            Iterator<LoggingEventWrapper> iter = unfilteredList.iterator();
            LoggingEventWrapper lastEvent = null;
            while (iter.hasNext()) {
                LoggingEventWrapper loggingEventWrapper = iter.next();
                if (ruleMediator.evaluate(loggingEventWrapper.getLoggingEvent(), null)) {
                    loggingEventWrapper.setDisplayed(true);
                    filteredList.add(loggingEventWrapper);
                    updateEventMillisDelta(loggingEventWrapper, lastEvent);
                    lastEvent = loggingEventWrapper;
                } else {
                    loggingEventWrapper.setDisplayed(false);
                }
            }
        }
        if (sortEnabled) sortVisibleRows();
    }

    private List<LoggingEventWrapper> history(boolean bounded) {
        return bounded ? new CyclicBufferList(cyclicBufferSize) : new ArrayList<>(cyclicBufferSize);
    }

    private void changeRetention(boolean bounded) {
        // A snapshot can deliver its first batch as soon as the tab opens.
        synchronized (mutex) {
            if (unfilteredList.isEmpty()) {
                unfilteredList = history(bounded);
                filteredList = history(bounded && !sortEnabled);
                return;
            }
        }
        changingRetention = true;
        propertySupport.firePropertyChange("refilter", false, true);
        var monitor = new ProgressMonitor(null, "Updating log history", "Updating stored events", 0, 100);
        monitor.setMillisToDecideToPopup(250);
        monitor.setMillisToPopup(500);
        var worker = new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                synchronized (mutex) {
                    var rows = history(bounded);
                    long bytes = 0;
                    int count = unfilteredList.size();
                    int index = 0;
                    for (var row : unfilteredList) {
                        setProgress((int) (++index * 100L / count));
                        if (bounded && row.retainedBytes() > byteLimit) {
                            oversizedCount++;
                            continue;
                        }
                        while (bounded
                                && (rows.size() == cyclicBufferSize || bytes > byteLimit - row.retainedBytes())) {
                            bytes -= rows.remove(0).retainedBytes();
                        }
                        bytes += row.retainedBytes();
                        rows.add(row);
                    }
                    retainedBytes = bytes;
                    unfilteredList = rows;
                    filteredList = history(bounded && !sortEnabled);
                    rebuildVisibleRows();
                }
                return null;
            }

            @Override
            protected void done() {
                monitor.close();
                try {
                    get();
                    fireTableDataChanged();
                    notifyCountListeners();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException ex) {
                    logger.error("Could not update log history", ex.getCause());
                } finally {
                    propertySupport.firePropertyChange("refilter", true, false);
                    changingRetention = false;
                    if (cyclic != bounded) changeRetention(cyclic);
                }
            }
        };
        worker.addPropertyChangeListener(event -> {
            if ("progress".equals(event.getPropertyName()) && !worker.isDone()) {
                monitor.setProgress((int) event.getNewValue());
            }
        });
        worker.execute();
    }
}

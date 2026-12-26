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
package org.apache.log4j.chainsaw.color;

import com.formdev.flatlaf.FlatLaf;
import java.awt.*;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.chainsaw.ChainsawConstants;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.rule.ColorRule;
import org.apache.log4j.rule.ExpressionRule;
import org.apache.log4j.rule.Rule;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * A colorizer supporting an ordered collection of ColorRules, including support for notification of
 * color rule changes via a propertyChangeListener and the 'colorrule' property.
 *
 * @author Scott Deboy &lt;sdeboy@apache.org&gt;
 */
public class RuleColorizer implements Colorizer {
    private static final Logger logger = LogManager.getLogger();
    public static final String PROPERTY_CHANGED_COLORRULE = "colorrule";

    private final List<ColorRule> rules;
    private final PropertyChangeSupport colorChangeSupport = new PropertyChangeSupport(this);

    private Rule findRule;
    private Rule loggerRule;

    private static final Color WARN_DEFAULT_COLOR = new Color(0xFFF0C9);
    private static final Color FATAL_OR_ERROR_DEFAULT_COLOR = new Color(0xFFE0E3);
    private static final Color DARK_WARN = new Color(0x594319);
    private static final Color DARK_ERROR = new Color(0x682F39);
    private static final Color MARKER_DEFAULT_COLOR = new Color(153, 255, 153);

    private static final String DEFAULT_WARN_EXPRESSION = "level == WARN";
    private static final String DEFAULT_FATAL_ERROR_EXCEPTION_EXPRESSION =
            "level == FATAL || level == ERROR || exception exists";
    private static final String DEFAULT_MARKER_EXPRESSION = "prop.marker exists";

    private static final Color DARK_SEARCH = new Color(0x23546B);

    public static Color searchBackground() {
        return FlatLaf.isLafDark() ? DARK_SEARCH : ChainsawConstants.FIND_LOGGER_BACKGROUND;
    }

    public static Color searchForeground() {
        return FlatLaf.isLafDark() ? Color.WHITE : ChainsawConstants.FIND_LOGGER_FOREGROUND;
    }

    public static boolean isSeverityBackground(Color color) {
        // Match only the built-in instances. A custom rule may use the same RGB value.
        return color == WARN_DEFAULT_COLOR
                || color == FATAL_OR_ERROR_DEFAULT_COLOR
                || color == DARK_WARN
                || color == DARK_ERROR;
    }

    public static List<ColorRule> defaultRules() {
        List<ColorRule> rulesList = new ArrayList<>();

        boolean dark = FlatLaf.isLafDark();
        Color foreground = dark ? Color.WHITE : Color.BLACK;
        String expression = DEFAULT_FATAL_ERROR_EXCEPTION_EXPRESSION;
        rulesList.add(new ColorRule(
                expression,
                ExpressionRule.getRule(expression),
                dark ? DARK_ERROR : FATAL_OR_ERROR_DEFAULT_COLOR,
                foreground));
        expression = DEFAULT_WARN_EXPRESSION;
        rulesList.add(new ColorRule(
                expression, ExpressionRule.getRule(expression), dark ? DARK_WARN : WARN_DEFAULT_COLOR, foreground));

        expression = DEFAULT_MARKER_EXPRESSION;
        rulesList.add(new ColorRule(
                expression,
                ExpressionRule.getRule(expression),
                dark ? new Color(0x24513F) : MARKER_DEFAULT_COLOR,
                foreground));

        return rulesList;
    }

    public RuleColorizer() {
        this.rules = defaultRules();
    }

    public void setLoggerRule(Rule loggerRule) {
        this.loggerRule = loggerRule;
        colorChangeSupport.firePropertyChange(PROPERTY_CHANGED_COLORRULE, false, true);
    }

    public void setFindRule(Rule findRule) {
        this.findRule = findRule;
        colorChangeSupport.firePropertyChange(PROPERTY_CHANGED_COLORRULE, false, true);
    }

    public Rule getFindRule() {
        return findRule;
    }

    public Rule getLoggerRule() {
        return loggerRule;
    }

    public void setRules(List<ColorRule> rules) {
        this.rules.clear();
        this.rules.addAll(rules);
        colorChangeSupport.firePropertyChange(PROPERTY_CHANGED_COLORRULE, false, true);
    }

    public List<ColorRule> getRules() {
        return rules;
    }

    public void addRule(ColorRule rule) {
        rules.add(rule);

        colorChangeSupport.firePropertyChange(PROPERTY_CHANGED_COLORRULE, false, true);
    }

    /**
     * {{@inheritDoc}
     */
    @Override
    public Color getBackgroundColor(ChainsawLoggingEvent event) {
        for (ColorRule rule : rules) {

            if ((rule.getBackgroundColor() != null) && (rule.evaluate(event, null))) {
                return rule.getBackgroundColor();
            }
        }

        return null;
    }

    /**
     * {{@inheritDoc}
     */
    @Override
    public Color getForegroundColor(ChainsawLoggingEvent event) {
        for (ColorRule rule : rules) {

            if ((rule.getForegroundColor() != null) && (rule.evaluate(event, null))) {
                return rule.getForegroundColor();
            }
        }

        return null;
    }

    public void addPropertyChangeListener(PropertyChangeListener listener) {
        colorChangeSupport.addPropertyChangeListener(listener);
    }

    /**
     * @param propertyName
     * @param listener
     */
    public void addPropertyChangeListener(String propertyName, PropertyChangeListener listener) {
        colorChangeSupport.addPropertyChangeListener(propertyName, listener);
    }

    public static String colorToRGBString(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    public static List<Color> getDefaultColors() {
        List<Color> vec = new ArrayList<>();

        vec.add(Color.white);
        vec.add(Color.black);
        vec.add(ChainsawConstants.COLOR_ODD_ROW_BACKGROUND);
        vec.add(searchBackground());

        vec.add(new Color(255, 255, 225));
        vec.add(new Color(255, 225, 255));
        vec.add(new Color(225, 255, 255));
        vec.add(new Color(255, 225, 225));
        vec.add(new Color(225, 255, 225));
        vec.add(new Color(225, 225, 255));
        vec.add(new Color(225, 225, 183));
        vec.add(new Color(225, 183, 225));
        vec.add(new Color(183, 225, 225));
        vec.add(new Color(183, 225, 183));
        vec.add(new Color(183, 183, 225));
        vec.add(new Color(232, 201, 169));
        vec.add(new Color(255, 255, 153));
        vec.add(new Color(255, 153, 153));
        vec.add(new Color(189, 156, 89));
        vec.add(new Color(255, 102, 102));
        vec.add(new Color(255, 177, 61));
        vec.add(new Color(61, 255, 61));
        vec.add(new Color(153, 153, 255));
        vec.add(new Color(255, 153, 255));

        return vec;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("RuleColorizer - %d rules", rules.size()));
        for (ColorRule rule : rules) {
            sb.append(System.lineSeparator());
            sb.append("  ");
            sb.append(rule.getRule().toString());
        }
        sb.append(System.lineSeparator());

        return sb.toString();
    }

    public void removePropertyChangeListener(String name, PropertyChangeListener listener) {
        colorChangeSupport.removePropertyChangeListener(name, listener);
    }
}

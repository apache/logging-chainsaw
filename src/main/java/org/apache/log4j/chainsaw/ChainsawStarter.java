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

import java.awt.*;
import java.security.AllPermission;
import java.security.CodeSource;
import java.security.PermissionCollection;
import java.security.Permissions;
import java.security.Policy;
import java.util.Properties;
import javax.swing.*;
import org.apache.commons.configuration2.AbstractConfiguration;
import org.apache.log4j.chainsaw.components.splash.SplashViewer;
import org.apache.log4j.chainsaw.logui.LogUI;
import org.apache.log4j.chainsaw.osx.OSXIntegration;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.LoggerContext;

public class ChainsawStarter {
    private static final Logger logger = LogManager.getLogger(ChainsawStarter.class);

    // Older Commons Logging versions route BeanUtils through JUL instead of Log4j.
    private static final java.util.logging.Logger BEAN_INTROSPECTOR =
            java.util.logging.Logger.getLogger("org.apache.commons.beanutils.FluentPropertyBeanIntrospector");

    static void configureGraphics(String openGL, Properties settings) {
        if (Boolean.parseBoolean(openGL)) {
            settings.setProperty("sun.java2d.opengl", "true");
            settings.setProperty("sun.java2d.metal", "false");
        }
    }

    /**
     * Starts Chainsaw by attaching a new instance to the Log4J main root Logger
     * via a ChainsawAppender, and activates itself
     */
    public static void main(String[] args) {
        if (BEAN_INTROSPECTOR.getLevel() == null) BEAN_INTROSPECTOR.setLevel(java.util.logging.Level.WARNING);
        configureGraphics(System.getenv("CHAINSAW_OPENGL"), System.getProperties());
        if (OSXIntegration.IS_OSX) {
            System.setProperty("apple.laf.useScreenMenuBar", "true");
        }

        SettingsManager settingsManager = new SettingsManager();

        AbstractConfiguration configuration = settingsManager.getGlobalConfiguration();
        EventQueue.invokeLater(() -> {
            String lookAndFeelClassName = configuration.getString("lookAndFeelClassName");
            if (lookAndFeelClassName == null || lookAndFeelClassName.trim().isEmpty()) {
                lookAndFeelClassName = com.formdev.flatlaf.FlatLightLaf.class.getName();
            }

            try {
                UIManager.setLookAndFeel(lookAndFeelClassName);
            } catch (Exception ex) {
                logger.error(ex);
            }
            createChainsawGUI(settingsManager);
        });
    }

    /**
     * Creates, activates, and then shows the Chainsaw GUI, optionally showing
     * the splash screen, and using the passed shutdown action when the user
     * requests to exit the application (if null, then Chainsaw will exit the vm)
     */
    public static void createChainsawGUI(SettingsManager settingsManager) {
        SplashViewer splashViewer = new SplashViewer();

        AbstractConfiguration configuration = settingsManager.getGlobalConfiguration();
        if (configuration.getBoolean("okToRemoveSecurityManager", false)) {
            System.setSecurityManager(null);
            // this SHOULD set the Policy/Permission stuff for any
            // code loaded from our custom classloader.
            // crossing fingers...
            Policy.setPolicy(new Policy() {
                @Override
                public PermissionCollection getPermissions(CodeSource codesource) {
                    Permissions perms = new Permissions();
                    perms.add(new AllPermission());
                    return (perms);
                }
            });
        }

        final LogUI logUI = new LogUI(settingsManager);
        final LoggerContext ctx = (LoggerContext) org.apache.logging.log4j.LogManager.getContext(false);
        logUI.chainsawAppender = ctx.getConfiguration().getAppender("chainsaw");

        if (configuration.getBoolean("showSplash", true)) {
            splashViewer.showSplash();
        }

        /**
         * TODO until we work out how JoranConfigurator might be able to have
         * configurable class loader, if at all.  For now we temporarily replace the
         * TCCL so that Plugins that need access to resources in
         * the Plugins directory can find them (this is particularly
         * important for the Web start version of Chainsaw
         */
        // configuration initialized here

        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            logger.error("Uncaught exception in thread {}", t.getName(), e);
        });

        EventQueue.invokeLater(() -> {
            try {
                logUI.activateViewer();
            } finally {
                splashViewer.removeSplash();
            }
        });

        logger.info("SecurityManager is now: {}", System.getSecurityManager());
    }
}

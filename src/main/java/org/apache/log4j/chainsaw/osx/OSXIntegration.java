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
package org.apache.log4j.chainsaw.osx;

import java.awt.Desktop;
import org.apache.log4j.chainsaw.logui.ChainsawWindows;

/**
 * This class leverages the 'Desktop' awt API in order to follow Mac-specific UI guidelines.
 * <p>
 *
 * @author psmith
 * @see "http://developer.apple.com/documentation/Java/index.html"
 */
public class OSXIntegration {
    public static final boolean IS_OSX = System.getProperty("os.name").startsWith("Mac OS X");

    public static void init(ChainsawWindows app) {
        var desktop = Desktop.getDesktop();
        if (desktop.isSupported(Desktop.Action.APP_MENU_BAR)) desktop.setDefaultMenuBar(app.defaultMenu());
        if (desktop.isSupported(Desktop.Action.APP_EVENT_REOPENED)) {
            desktop.addAppEventListener((java.awt.desktop.AppReopenedListener) e -> app.reopen());
        }
        if (desktop.isSupported(Desktop.Action.APP_ABOUT))
            desktop.setAboutHandler(e -> app.reopen().showAboutBox());
        if (desktop.isSupported(Desktop.Action.APP_PREFERENCES)) {
            desktop.setPreferencesHandler(e -> app.reopen().showApplicationPreferences());
        }
        if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
            desktop.setQuitHandler((event, response) -> {
                if (app.quit()) response.performQuit();
                else response.cancelQuit();
            });
        }
    }
}

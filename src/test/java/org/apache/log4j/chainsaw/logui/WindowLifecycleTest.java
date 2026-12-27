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
package org.apache.log4j.chainsaw.logui;

import static org.junit.Assert.*;

import java.awt.GraphicsEnvironment;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.prefs.SettingsManager;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class WindowLifecycleTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void reopenAndQuitWithOrWithoutWindows() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        var previous = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.getRoot().getAbsolutePath());
            SwingUtilities.invokeAndWait(() -> {
                var settings = new SettingsManager();
                var confirmed = new AtomicBoolean();
                var exited = new AtomicBoolean();
                var app = new ChainsawWindows(settings, true, () -> confirmed.get(), () -> exited.set(true));
                var first = app.newWindow();
                try {
                    assertSame(first, app.reopen());
                    first.closeSelectedTab();
                    assertFalse(first.isDisplayable());
                    assertFalse(exited.get());
                    assertEquals(0, settings.getGlobalConfiguration().listenerCount());
                    var menu = app.defaultMenu();
                    menu.getMenu(0).getItem(0).doClick(0);
                    var second = app.active();
                    assertTrue(second.isShowing());
                    assertNotSame(first, second);
                    var third = app.newWindow();
                    assertFalse(app.quit());
                    assertTrue(second.isShowing());
                    assertTrue(third.isShowing());
                    confirmed.set(true);
                    assertTrue(app.quit());
                    assertFalse(second.isDisplayable());
                    assertFalse(third.isDisplayable());
                    assertTrue(exited.get());
                    assertEquals(0, settings.getGlobalConfiguration().listenerCount());
                } finally {
                    confirmed.set(true);
                    if (!exited.get()) app.quit();
                }
                exited.set(false);
                var desktop = new ChainsawWindows(settings, false, () -> true, () -> exited.set(true));
                desktop.newWindow().closeSelectedTab();
                assertTrue(exited.get());
            });
        } finally {
            System.setProperty("user.home", previous);
        }
    }
}

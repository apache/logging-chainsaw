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

import static org.junit.Assert.*;

import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import javax.swing.SwingUtilities;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LazyLogWindowTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private LazyLogWindow window;

    @Test
    public void opensAndNavigatesWithoutBlockingSwing() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        var path = folder.newFile().toPath();
        Files.writeString(path, "start\n" + "middle\n".repeat(22000) + "finish");
        try {
            SwingUtilities.invokeAndWait(() -> {
                window = new LazyLogWindow(null, path);
                window.setVisible(true);
                assertTrue(window.text.getText().isEmpty());
            });
            await("start");
            SwingUtilities.invokeAndWait(() -> window.last.doClick());
            await("finish");
            SwingUtilities.invokeAndWait(() -> window.first.doClick());
            await("start");
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (window != null) window.dispose();
            });
        }
    }

    private void await(String value) throws Exception {
        for (int i = 0; i < 200; i++) {
            boolean[] found = {false};
            SwingUtilities.invokeAndWait(() -> found[0] = window.text.getText().contains(value));
            if (found[0]) return;
            Thread.sleep(25);
        }
        fail("Missing page text " + value);
    }
}

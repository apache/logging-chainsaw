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

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SourceFrameTest {
    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    @Test
    public void readsInnerClassesAndPreservesUnknownLocations() {
        var frame = SourceFrame.parse("  at payments@1.2/shop.orders.Payment$Client.read(Payment.java:31)");
        assertEquals("shop.orders.Payment$Client", frame.type);
        assertEquals("read", frame.method);
        assertEquals("Payment.java", frame.file);
        assertEquals(31, frame.line);
        assertEquals("Unknown Source", SourceFrame.parse("at demo.Generated.run(Unknown Source)").file);
        assertEquals(0, SourceFrame.parse("at demo.Job.run(Job.java)").line);
        assertEquals("Native Method", SourceFrame.parse("at demo.Job.run(Native Method)").file);
        assertNull(SourceFrame.parse("Caused by: java.io.IOException"));
    }

    @Test
    public void returnsEveryMatchingModuleButNeverFollowsLinksOrLogPaths() throws Exception {
        Path root = project.newFolder("repo").toPath().toRealPath();
        for (String module : new String[] {"one", "two"}) {
            Files.createDirectories(root.resolve(module + "/src/main/java/shop/orders"));
            Files.writeString(root.resolve(module + "/src/main/java/shop/orders/Payment.java"), "first\nsecond\nthird");
        }
        Files.createFile(root.resolve("Payment.java"));
        Path outside = project.newFolder("outside").toPath();
        Files.createDirectories(outside.resolve("shop/orders"));
        Files.createFile(outside.resolve("shop/orders/Payment.java"));
        Files.createSymbolicLink(root.resolve("link"), outside);
        Files.createDirectories(root.resolve("other/shop/orders"));
        Files.createSymbolicLink(
                root.resolve("other/shop/orders/Payment.java"), outside.resolve("shop/orders/Payment.java"));
        var frame = SourceFrame.parse("at shop.orders.Payment$Client.read(Payment.java:2)");
        var matches = frame.find(root);
        assertEquals(
                java.util.List.of(
                        root.resolve("one/src/main/java/shop/orders/Payment.java"),
                        root.resolve("two/src/main/java/shop/orders/Payment.java")),
                matches);
        assertEquals("first\nsecond\nthird", frame.preview(root, matches.get(0)));
        assertThrows(
                java.io.IOException.class, () -> frame.preview(root, root.resolve("link/shop/orders/Payment.java")));
        for (String file : new String[] {
            "../../Payment.java", "/Payment.java", "..\\Payment.java", "Payment.java;run", "Unknown Source"
        }) {
            assertTrue(SourceFrame.parse("at shop.orders.Payment.read(" + file + ":2)")
                    .find(root)
                    .isEmpty());
        }
    }

    @Test
    public void selectsTheExactLineAndPassesSeparateArgumentsToIntellij() throws Exception {
        Path root = project.newFolder("checkout with spaces").toPath().toRealPath();
        Path file = Files.writeString(root.resolve("Main.java"), "first\nsecond\nthird");
        var frame = SourceFrame.parse("at Main.run(Main.java:2)");
        var launcher = root.resolve("idea");
        var preview = new javax.swing.JTextArea(frame.preview(root, file));
        assertTrue(frame.selectLine(preview));
        assertEquals("second", preview.getSelectedText());
        assertEquals(
                java.util.List.of(launcher.toString(), "--line", "2", file.toString()),
                frame.command(launcher, root, file));
        for (String location : new String[] {"Main.java:999", "Main.java", "Main.java:999999999999"}) {
            var missing = SourceFrame.parse("at Main.run(" + location + ")");
            assertFalse(missing.selectLine(preview));
            assertThrows(java.io.IOException.class, () -> missing.command(launcher, root, file));
        }
    }

    @Test
    public void findsTheCaretFrameWithoutUsingOtherLines() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var pane = new javax.swing.JEditorPane();
            pane.setText("java.lang.Error\n\tat shop.Task.run(Task.java:7)\n\t... 1 more");
            pane.setCaretPosition(0);
            assertNull(SourceFrame.atCaret(pane));
            pane.setCaretPosition(pane.getText().indexOf("Task.java"));
            assertEquals(7, SourceFrame.atCaret(pane).line);
            pane.setCaretPosition(pane.getDocument().getLength());
            assertNull(SourceFrame.atCaret(pane));
        });
    }

    @Test
    public void offersSourceOnlyOnVisibleFramesAndKeepsUnknownValuesCopyable() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var pane = new javax.swing.JEditorPane();
            var navigation = new TraceNavigation(pane);
            navigation.showTrace("java.lang.Error\n\tat shop.Task.run(Unknown Source)");
            var action = java.util.Arrays.stream(navigation.controls.getComponents())
                    .filter(c ->
                            c instanceof javax.swing.JButton && "Source".equals(((javax.swing.JButton) c).getText()))
                    .map(c -> (javax.swing.JButton) c)
                    .findFirst()
                    .orElseThrow();
            assertFalse(action.isEnabled());
            pane.setCaretPosition(pane.getDocument().getLength());
            assertTrue(action.isEnabled());
            var details = SourceView.details(SourceFrame.atCaret(pane));
            assertFalse(details.isEditable());
            assertTrue(details.getText().contains("shop.Task"));
            assertTrue(details.getText().contains("run"));
            assertTrue(details.getText().contains("Unknown Source"));
            navigation.showTrace(null);
            assertFalse(action.isEnabled());
        });
    }

    @Test
    public void showsLocalRevisionOnlyForReadableInProjectRefs() throws Exception {
        Path root = project.newFolder("repo").toPath().toRealPath();
        assertEquals("unknown", SourceFrame.revision(root));
        Path git = Files.createDirectories(root.resolve(".git"));
        String hash = "1234567890abcdef1234567890abcdef12345678";
        Files.writeString(git.resolve("HEAD"), hash + "\n");
        assertEquals("1234567890ab", SourceFrame.revision(root));
        Files.createDirectories(git.resolve("refs/heads"));
        Files.writeString(git.resolve("refs/heads/main"), hash + "\n");
        Files.writeString(git.resolve("HEAD"), "ref: refs/heads/main\n");
        assertEquals("1234567890ab", SourceFrame.revision(root));
        Files.writeString(git.resolve("HEAD"), "ref: refs/heads/../../../../outside\n");
        Files.writeString(root.getParent().resolve("outside"), hash);
        assertEquals("unknown", SourceFrame.revision(root));
    }

    @Test
    public void rejectsBatchLaunchersAndChangedSourceLinks() throws Exception {
        Path root = project.newFolder("repo").toPath().toRealPath();
        Path file = Files.writeString(root.resolve("Main.java"), "first");
        var frame = SourceFrame.parse("at Main.run(Main.java:1)");
        assertThrows(java.io.IOException.class, () -> frame.command(root.resolve("idea.CMD"), root, file));
        assertThrows(java.io.IOException.class, () -> frame.command(root.resolve("idea.bat"), root, file));
        Path external = Files.writeString(root.getParent().resolve("Main.java"), "external");
        Files.delete(file);
        Files.createSymbolicLink(file, external);
        assertThrows(java.io.IOException.class, () -> frame.command(root.resolve("idea"), root, file));
    }
}

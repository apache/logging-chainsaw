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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class KubernetesTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private ProcessBuilder cli() {
        return new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                Fake.class.getName(),
                home.getRoot().toString());
    }

    public static class Fake {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var flags = List.of(args).subList(1, args.length);
            if (flags.equals(List.of("config", "get-contexts", "-o", "name"))) {
                System.out.println("dev east@team");
                System.out.println("qa");
                return;
            }
            if (!flags.contains("--context=dev east@team")) System.exit(2);
            if (flags.contains("namespaces")) {
                if (Files.exists(dir.resolve("restricted"))) {
                    System.err.println("Forbidden: private diagnostic");
                    System.exit(1);
                }
                System.out.println("shop");
                return;
            }
            if (!flags.contains("--namespace=shop")) System.exit(3);
            if (flags.contains("pods") && flags.contains("--selector=app=checkout")) {
                if (Files.exists(dir.resolve("rollout"))) System.out.println("api-2\tuid2\tweb");
                else System.out.println("api-1\tuid1\tweb proxy");
                return;
            }
            if (flags.contains("api-2") && flags.contains("--container=web")) {
                System.out.println("INFO shop.Cart - replacement");
                Thread.sleep(15000);
                return;
            }
            if (flags.contains("pods")) {
                System.out.println("api-1\tweb proxy");
                System.out.println("orders-2\tworker");
                return;
            }
            if (flags.contains("orders-2") && flags.contains("--container=worker")) {
                Files.writeString(
                        dir.resolve("other"),
                        Long.toString(ProcessHandle.current().pid()));
                System.out.println("2026-01-01 11:00:00.001 [main] INFO shop.Orders - created");
                Thread.sleep(15000);
                return;
            }
            if (flags.equals(List.of(
                    "--context=dev east@team",
                    "--namespace=shop",
                    "logs",
                    "api-1",
                    "--container=web",
                    "--tail=250",
                    "--follow"))) {
                Files.writeString(
                        dir.resolve("pid"),
                        Long.toString(ProcessHandle.current().pid()));
                System.err.println("private diagnostic");
                System.out.println(
                        "2026-01-01 11:00:00.002 [main] ERROR shop.Cart - denied\n    at shop.Cart.pay(Cart.java:7)");
                Thread.sleep(15000);
                return;
            }
            System.err.println("private output");
            System.exit(4);
        }
    }

    @Test
    public void discoversPodsWithTheirOwnContainersWithoutChangingContexts() throws Exception {
        var kube = new Kubernetes(this::cli);
        assertEquals(List.of("dev east@team", "qa"), kube.contexts());
        assertEquals(List.of("shop"), kube.namespaces("dev east@team"));
        assertEquals(
                List.of(
                        new Kubernetes.Pod("api-1", List.of("web", "proxy")),
                        new Kubernetes.Pod("orders-2", List.of("worker"))),
                kube.pods("dev east@team", "shop"));
    }

    @Test
    public void followsOnlySelectedContainerAndStopsTheProcess() throws Exception {
        var kube = new Kubernetes(this::cli);
        var target = new Kubernetes.Target("dev east@team", "shop", "api-1", "web");
        var source = kube.stream(target, s -> {});
        assertTrue(source.getSourceLabel().contains("shop/api-1/web"));
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        source.addChainsawEventBatchListener(events::addAll);
        source.start();
        try {
            var event = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(event);
            assertEquals("shop.Cart", event.m_logger);
            assertTrue(event.getOriginalMessage().contains("Cart.java:7"));
            assertTrue(source.getStreamStatus().startsWith("Kubernetes running"));
            assertTrue(source.matchesOpenSource(kube.stream(target, s -> {}), false));
            assertTrue(events.isEmpty());
        } finally {
            source.shutdown();
        }
        var process = ProcessHandle.of(
                Long.parseLong(Files.readString(home.getRoot().toPath().resolve("pid"))));
        if (process.isPresent()) process.get().onExit().get(3, TimeUnit.SECONDS);
        assertFalse(source.isRunning());
    }

    @Test
    public void combinesIndependentReadersAndStopsBoth() throws Exception {
        var kube = new Kubernetes(this::cli);
        var api = new Kubernetes.Target("dev east@team", "shop", "api-1", "web");
        var orders = new Kubernetes.Target("dev east@team", "shop", "orders-2", "worker");
        var source = kube.stream(new Kubernetes.Group(List.of(api, orders)), s -> {});
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        source.addChainsawEventBatchListener(events::addAll);
        source.start();
        try {
            var messages = new java.util.HashMap<String, String>();
            for (int i = 0; i < 2; i++) {
                var event = events.poll(5, TimeUnit.SECONDS);
                assertNotNull(event);
                messages.put(
                        event.getProperty("POD") + "/" + event.getProperty("CONTAINER"), event.getOriginalMessage());
            }
            assertTrue(messages.get("api-1/web").contains("Cart.java:7"));
            assertTrue(messages.get("orders-2/worker").contains("created"));
            assertTrue(
                    source.matchesOpenSource(kube.stream(new Kubernetes.Group(List.of(orders, api)), s -> {}), false));
        } finally {
            source.shutdown();
        }
        for (String file : List.of("pid", "other")) {
            var process = ProcessHandle.of(
                    Long.parseLong(Files.readString(home.getRoot().toPath().resolve(file))));
            if (process.isPresent()) process.get().onExit().get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    public void followsReplacementByLabelWithoutReplayingExistingReaders() throws Exception {
        var selection = new Kubernetes.ByLabel("dev east@team", "shop", "app=checkout", "web");
        var library = new BookmarkLibrary(home.getRoot().toPath());
        library.addKubernetes("Checkout", selection);
        assertEquals(selection, library.entries().getFirst().kubernetes);
        var source = new Kubernetes(this::cli, 200).stream(selection, s -> {});
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        source.addChainsawEventBatchListener(events::addAll);
        source.start();
        try {
            assertEquals("api-1", events.poll(5, TimeUnit.SECONDS).getProperty("POD"));
            home.newFile("rollout");
            assertEquals("api-2", events.poll(5, TimeUnit.SECONDS).getProperty("POD"));
            var old = ProcessHandle.of(
                    Long.parseLong(Files.readString(home.getRoot().toPath().resolve("pid"))));
            if (old.isPresent()) old.get().onExit().get(3, TimeUnit.SECONDS);
            assertNull(events.poll(900, TimeUnit.MILLISECONDS));
        } finally {
            source.shutdown();
        }
    }

    @Test
    public void combinedTabOrdersByTimeAndFiltersByPod() throws Exception {
        org.junit.Assume.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        var group = new Kubernetes.Group(List.of(
                new Kubernetes.Target("dev east@team", "shop", "api-1", "web"),
                new Kubernetes.Target("dev east@team", "shop", "orders-2", "worker")));
        var source = new Kubernetes(this::cli).stream(group, s -> {});
        var ref = new java.util.concurrent.atomic.AtomicReference<org.apache.log4j.chainsaw.logui.LogUI>();
        String old = System.setProperty("user.home", home.getRoot().getAbsolutePath());
        try {
            SwingUtilities.invokeAndWait(() -> {
                var ui = new org.apache.log4j.chainsaw.logui.LogUI(
                        new org.apache.log4j.chainsaw.prefs.SettingsManager());
                ref.set(ui);
                ui.activateViewer();
                ui.openRemoteLog(source);
            });
            var ui = ref.get();
            await(() -> ui.getCurrentLogPanel().getFilteredEvents().size() == 2);
            SwingUtilities.invokeAndWait(() -> {
                var panel = ui.getCurrentLogPanel();
                var table = FileSaveActionTest.findTable(panel, 2);
                assertEquals(
                        "orders-2", table.getValueAt(0, table.getColumnModel().getColumnIndex("POD")));
                assertEquals("web", table.getValueAt(1, table.getColumnModel().getColumnIndex("CONTAINER")));
                panel.setRefineFocusText("PROP.POD == 'api-1'");
            });
            await(() -> ui.getCurrentLogPanel().getFilteredEvents().size() == 1);
            SwingUtilities.invokeAndWait(() -> assertEquals(
                    "api-1",
                    ui.getCurrentLogPanel()
                            .getFilteredEvents()
                            .getFirst()
                            .getLoggingEvent()
                            .getProperty("POD")));
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                source.shutdown();
                if (ref.get() != null) ref.get().dispose();
            });
            System.setProperty("user.home", old);
        }
    }

    @Test
    public void savesOnlyTheSelectedNamesAndRejectsBrokenBookmarks() throws Exception {
        Path root = home.getRoot().toPath();
        var library = new BookmarkLibrary(root);
        var target = new Kubernetes.Target("dev east@team", "shop", "api-1", "web");
        library.addKubernetes("Checkout", target);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> library.addKubernetes("Checkout", target));
        var entry = library.entries().getFirst();
        assertTrue(entry.matches("Kubernetes"));
        assertTrue(entry.matches("shop/api-1/web"));
        var props = new java.util.Properties();
        try (var in = Files.newInputStream(entry.record)) {
            props.load(in);
        }
        assertEquals(java.util.Set.of("context", "namespace", "pod", "container"), props.keySet());
        library.update(entry, "Services", true);
        var saved = new BookmarkLibrary(root).entries().getFirst();
        assertEquals(target, saved.kubernetes);
        assertTrue(saved.favourite);
        assertTrue(saved.available());
        Files.writeString(entry.record, "context=dev\nnamespace=shop\npod=--help\ncontainer=web\n");
        assertFalse(library.entries().getFirst().available());
        assertThrows(IllegalArgumentException.class, () -> library.addKubernetes("../oops", target));
    }

    private static void await(java.util.function.BooleanSupplier ready) throws Exception {
        var seen = new java.util.concurrent.atomic.AtomicBoolean();
        for (int i = 0; i < 200; i++) {
            SwingUtilities.invokeAndWait(() -> seen.set(ready.getAsBoolean()));
            if (seen.get()) return;
            Thread.sleep(25);
        }
        fail("Picker did not finish loading");
    }

    @Test
    public void acceptsKnownNamespaceWhenListingIsForbiddenAndClearsStalePods() throws Exception {
        home.newFile("restricted");
        var ref = new java.util.concurrent.atomic.AtomicReference<KubernetesPicker>();
        SwingUtilities.invokeAndWait(() -> ref.set(new KubernetesPicker(new Kubernetes(this::cli))));
        var picker = ref.get();
        try {
            await(() -> picker.contexts.getItemCount() == 2);
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(picker.open.isEnabled());
                assertNull(picker.contexts.getSelectedItem());
                picker.contexts.setSelectedIndex(0);
            });
            await(() -> picker.namespaces.isEnabled());
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(picker.status.getText().contains("private"));
                picker.namespaces.getEditor().setItem("shop");
                picker.listPods.doClick();
            });
            await(() -> picker.pods.getItemCount() == 2);
            SwingUtilities.invokeAndWait(() -> {
                picker.pods.setSelectedIndex(0);
                picker.containers.setSelectedItem("proxy");
                assertTrue(picker.save.isEnabled());
                assertEquals(new Kubernetes.Target("dev east@team", "shop", "api-1", "proxy"), picker.selected());
                picker.pods.setSelectedIndex(1);
                assertEquals("worker", picker.selected().container());
                picker.labelMode.doClick();
                assertFalse(picker.open.isEnabled());
                picker.labelFilter.setText("app=checkout");
                assertTrue(picker.open.isEnabled());
                assertEquals(
                        new Kubernetes.ByLabel("dev east@team", "shop", "app=checkout", "worker"), picker.selection());
                picker.labelMode.doClick();
                picker.addToTab.doClick();
                picker.pods.setSelectedIndex(0);
                picker.addToTab.doClick();
                var group = new Kubernetes.Group(List.of(
                        new Kubernetes.Target("dev east@team", "shop", "api-1", "web"),
                        new Kubernetes.Target("dev east@team", "shop", "orders-2", "worker")));
                assertEquals(group, picker.selection());
                var library = new BookmarkLibrary(home.getRoot().toPath());
                try {
                    library.addKubernetes("Checkout", picker.selection());
                    assertEquals(group, library.entries().getFirst().kubernetes);
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
                picker.namespaces.getEditor().setItem("billing");
                assertNull(picker.selection());
                assertFalse(picker.open.isEnabled());
                assertNull(picker.selected());
            });
        } finally {
            SwingUtilities.invokeAndWait(picker::cancel);
        }
    }

    @Test
    public void missingKubectlExplainsWhichToolToInstall() {
        var kube = new Kubernetes(() -> new ProcessBuilder(
                home.getRoot().toPath().resolve("missing-kubectl").toString()));
        var error = assertThrows(java.io.IOException.class, kube::contexts);
        assertTrue(error.getMessage(), error.getMessage().contains("kubectl"));
    }

    @Test
    public void rejectsInvalidKubernetesNamesBeforeStartingAProcess() {
        var label = "a".repeat(63);
        new Kubernetes.Target("qa", label, "api.0", label);
        assertThrows(IllegalArgumentException.class, () -> new Kubernetes.Target("qa", label + "a", "app", "web"));
        assertThrows(IllegalArgumentException.class, () -> new Kubernetes.Target("qa", "shop", "x".repeat(254), "web"));
        assertThrows(IllegalArgumentException.class, () -> new Kubernetes.Target("qa", "shop", "api..0", "web"));
        assertThrows(IllegalArgumentException.class, () -> new Kubernetes.Target("qa", "shop", "api", "web.1"));
    }

    @Test
    public void missingPodEndsWithoutReconnectingOrDisplayingDiagnostics() throws Exception {
        var kube = new Kubernetes(this::cli);
        var status = new LinkedBlockingQueue<String>();
        var source = kube.stream(new Kubernetes.Target("dev east@team", "shop", "gone", "web"), status::add);
        var events = new LinkedBlockingQueue<ChainsawLoggingEvent>();
        source.addChainsawEventBatchListener(events::addAll);
        source.start();
        try {
            var failure = status.poll(5, TimeUnit.SECONDS);
            assertNotNull(failure);
            assertTrue(failure, failure.contains("kubectl logs exited"));
            assertFalse(failure.contains("private"));
            assertTrue(events.isEmpty());
            assertEquals("Kubernetes failed", source.getStreamStatus());
            assertFalse(source.isRunning());
        } finally {
            source.shutdown();
        }
    }
}

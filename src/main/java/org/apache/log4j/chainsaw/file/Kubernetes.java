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

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.apache.log4j.chainsaw.source.TextLogSource;

final class Kubernetes {
    private final Supplier<ProcessBuilder> cli;

    private final long refreshMillis;

    Kubernetes(Supplier<ProcessBuilder> cli) {
        this(cli, 10000);
    }

    Kubernetes(Supplier<ProcessBuilder> cli, long refreshMillis) {
        this.refreshMillis = refreshMillis;
        this.cli = cli;
    }

    static boolean validLabel(String value) {
        return value != null && value.length() <= 63 && validPart(value);
    }

    private static boolean validPart(String value) {
        return !value.startsWith("-") && !value.endsWith("-") && value.matches("[a-z0-9-]++");
    }

    sealed interface Selection {
        String label();
    }

    static final int LIMIT = 8;

    record Group(List<Target> targets) implements Selection {
        Group {
            targets = targets.stream()
                    .distinct()
                    .sorted(java.util.Comparator.comparing(Target::label))
                    .toList();
            if (targets.size() < 2
                    || targets.size() > LIMIT
                    || targets.stream().map(Target::context).distinct().count() != 1
                    || targets.stream().map(Target::namespace).distinct().count() != 1)
                throw new IllegalArgumentException("Select 2 to " + LIMIT + " containers in one namespace.");
        }

        public String label() {
            var first = targets.getFirst();
            return first.context() + " · " + first.namespace() + " · " + first.pod() + " +" + (targets.size() - 1);
        }
    }

    record ByLabel(String context, String namespace, String selector, String container) implements Selection {
        ByLabel {
            validateScope(context, namespace, container);
            if (selector == null
                    || selector.length() > 380
                    || !selector.matches("[A-Za-z0-9._/-]++=[A-Za-z0-9._-]{1,63}"))
                throw new IllegalArgumentException("Enter one label such as app=checkout.");
        }

        public String label() {
            return context + " · " + namespace + " · " + selector + " / " + container;
        }
    }

    private static void validateScope(String context, String namespace, String container) {
        if (context == null || context.isBlank() || context.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Select a Kubernetes context.");
        if (!validLabel(namespace) || !validLabel(container))
            throw new IllegalArgumentException("Check the namespace and container names.");
    }

    record Target(String context, String namespace, String pod, String container) implements Selection {
        Target {
            validateScope(context, namespace, container);
            if (pod == null
                    || pod.length() > 253
                    || !Arrays.stream(pod.split("\\.", -1)).allMatch(Kubernetes::validPart))
                throw new IllegalArgumentException("Check the namespace, pod and container names.");
        }

        @Override
        public String toString() {
            return pod + "/" + container;
        }

        public String label() {
            return context + " · " + namespace + "/" + pod + "/" + container;
        }
    }

    TextLogSource stream(Selection selection, Consumer<String> status) {
        if (selection instanceof Target target) return single(target, status);
        var identity = selection instanceof Group group
                ? group.targets().stream().map(Target::label).toList()
                : List.of(selection.label());
        return TextLogSource.combinedKubernetes(
                "Kubernetes · " + selection.label(),
                identity,
                (listener, state) -> follow(selection, listener, state, status),
                status);
    }

    // A replacement may reuse a pod name. Keep the UID separate from the displayed name.
    private record Instance(Target target, String uid) {}

    private List<Instance> instances(Selection selection) throws IOException, InterruptedException {
        if (selection instanceof Group group)
            return group.targets().stream().map(t -> new Instance(t, "")).toList();
        var label = (ByLabel) selection;
        var matches = new ArrayList<Instance>();
        for (String line : list(
                "Cannot refresh pods. Check your label and permissions.",
                "--context=" + label.context(),
                "--namespace=" + label.namespace(),
                "get",
                "pods",
                "--selector=" + label.selector(),
                "--field-selector=status.phase=Running",
                "-o=jsonpath={range .items[*]}{.metadata.name}{\"\\t\"}{.metadata.uid}{\"\\t\"}{.spec.containers[*].name}{\"\\n\"}{end}")) {
            var parts = line.split("\\t");
            if (parts.length != 3 || parts[1].isBlank()) throw new IOException("Unexpected Kubernetes pod listing.");
            if (Arrays.asList(parts[2].split(" +")).contains(label.container())) {
                matches.add(new Instance(
                        new Target(label.context(), label.namespace(), parts[0], label.container()), parts[1]));
                if (matches.size() > LIMIT)
                    throw new IOException("More than " + LIMIT + " containers match. Choose a narrower label.");
            }
        }
        return matches;
    }

    private void follow(
            Selection selection,
            org.apache.log4j.chainsaw.ChainsawEventBatchListener listener,
            Consumer<String> state,
            Consumer<String> status)
            throws InterruptedException, IOException {
        var readers = new java.util.LinkedHashMap<Instance, TextLogSource>();
        var wanted = instances(selection);
        boolean dynamic = selection instanceof ByLabel;
        String previous = "";
        try {
            do {
                var current = wanted;
                readers.entrySet().removeIf(entry -> {
                    if (current.contains(entry.getKey())) return false;
                    entry.getValue().shutdown();
                    return true;
                });
                for (var instance : wanted) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    // Do not reopen an ended reader and replay its tail on every refresh.
                    if (readers.containsKey(instance)) continue;
                    var target = instance.target();
                    var reader = single(target, status);
                    readers.put(instance, reader);
                    reader.addChainsawEventBatchListener(batch -> {
                        for (var event : batch) {
                            event.setProperty("POD", target.pod());
                            event.setProperty("CONTAINER", target.container());
                        }
                        listener.receiveChainsawEventBatch(batch);
                    });
                    reader.start();
                }
                long active = readers.values().stream()
                        .filter(TextLogSource::isRunning)
                        .count();
                if (!dynamic && active == 0) {
                    if (readers.values().stream()
                            .anyMatch(reader -> "Kubernetes failed".equals(reader.getStreamStatus())))
                        throw new IOException("Check the selected pods and permissions.");
                    return;
                }
                String message = readers.isEmpty()
                        ? "Kubernetes · waiting for matching pods"
                        : "Kubernetes running · " + active + "/" + readers.size() + " containers";
                if (!message.equals(previous)) state.accept(message);
                previous = message;
                Thread.sleep(dynamic ? refreshMillis : 500);
                if (dynamic) wanted = instances(selection);
            } while (true);
        } finally {
            readers.values().forEach(TextLogSource::shutdown);
        }
    }

    private TextLogSource single(Target target, Consumer<String> status) {
        return TextLogSource.kubernetes(
                "Kubernetes · " + target.label(),
                command(
                        "--context=" + target.context(),
                        "--namespace=" + target.namespace(),
                        "logs",
                        target.pod(),
                        "--container=" + target.container(),
                        "--tail=250",
                        "--follow"),
                status);
    }

    record Pod(String name, List<String> containers) {
        @Override
        public String toString() {
            return name;
        }
    }

    private ProcessBuilder command(String... args) {
        var builder = cli.get();
        builder.command().addAll(List.of(args));
        return builder;
    }

    private List<String> list(String failure, String... args) throws IOException, InterruptedException {
        return Arrays.stream(SourceDiscovery.list(command(args), failure, "kubectl"))
                .filter(line -> !line.isBlank())
                .toList();
    }

    List<String> contexts() throws IOException, InterruptedException {
        return list("Cannot read Kubernetes contexts. Check your kubeconfig.", "config", "get-contexts", "-o", "name");
    }

    List<String> namespaces(String context) throws IOException, InterruptedException {
        return list(
                "Cannot list namespaces. Enter a namespace and press Enter.",
                "--context=" + context,
                "get",
                "namespaces",
                "--output=custom-columns=NAME:.metadata.name",
                "--no-headers");
    }

    List<Pod> pods(String context, String namespace) throws IOException, InterruptedException {
        var pods = new ArrayList<Pod>();
        for (String line : list(
                "Cannot list pods. Check your namespace and Kubernetes access.",
                "--context=" + context,
                "--namespace=" + namespace,
                "get",
                "pods",
                "-o=jsonpath={range .items[*]}{.metadata.name}{\"\\t\"}{.spec.containers[*].name}{\"\\n\"}{end}")) {
            String[] fields = line.split("\\t");
            if (fields.length != 2) throw new IOException("Unexpected Kubernetes pod listing.");
            pods.add(new Pod(fields[0], List.of(fields[1].split(" +"))));
        }
        return pods;
    }
}

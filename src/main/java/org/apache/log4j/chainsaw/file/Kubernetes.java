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

    Kubernetes(Supplier<ProcessBuilder> cli) {
        this.cli = cli;
    }

    static boolean validLabel(String value) {
        return value != null && value.length() <= 63 && validPart(value);
    }

    private static boolean validPart(String value) {
        return !value.startsWith("-") && !value.endsWith("-") && value.matches("[a-z0-9-]++");
    }

    record Target(String context, String namespace, String pod, String container) {
        Target {
            if (context == null || context.isBlank() || context.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Select a Kubernetes context.");
            if (!validLabel(namespace)
                    || !validLabel(container)
                    || pod == null
                    || pod.length() > 253
                    || !Arrays.stream(pod.split("\\.", -1)).allMatch(Kubernetes::validPart))
                throw new IllegalArgumentException("Check the namespace, pod and container names.");
        }

        String label() {
            return context + " · " + namespace + "/" + pod + "/" + container;
        }
    }

    TextLogSource stream(Target target, Consumer<String> status) {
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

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
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

final class SourceDiscovery {
    private SourceDiscovery() {}

    static String[] list(ProcessBuilder builder, String failure) throws IOException, InterruptedException {
        String tool =
                switch (builder.command().getFirst()) {
                    case "ssh" -> "SSH";
                    case "sh" -> "sh";
                    default -> "Docker";
                };
        return list(builder, failure, tool);
    }

    static String[] list(ProcessBuilder builder, String failure, String tool) throws IOException, InterruptedException {
        Process process;
        try {
            process = builder.start();
        } catch (IOException ex) {
            throw new IOException("Cannot start " + tool + ". Check that the CLI is on PATH.", ex);
        }
        try {
            process.getOutputStream().close();
            var output = new FutureTask<>(() -> {
                try (var stream = process.getInputStream()) {
                    byte[] data = stream.readNBytes(1048577);
                    if (data.length > 1048576) {
                        process.destroyForcibly();
                        throw new IOException("Source listing exceeds 1 MiB.");
                    }
                    return new String(data, StandardCharsets.UTF_8);
                }
            });
            var errors = new FutureTask<>(() -> {
                try (var stream = process.getErrorStream()) {
                    byte[] data = stream.readNBytes(8192);
                    stream.transferTo(java.io.OutputStream.nullOutputStream());
                    return new String(data, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                }
            });
            Thread.startVirtualThread(output);
            Thread.startVirtualThread(errors);
            if (!process.waitFor(18, TimeUnit.SECONDS))
                throw new IOException("Connection timed out. Check the host and retry.");
            String text = output.get(2, TimeUnit.SECONDS);
            if (process.exitValue() != 0) {
                String diagnostic = errors.get(2, TimeUnit.SECONDS);
                if ("kubectl".equals(tool)) throw new IOException(failure);
                boolean local = "sh".equals(tool);
                if (!local
                        && (diagnostic.contains("host key verification failed")
                                || diagnostic.contains("remote host identification has changed")))
                    throw new IOException("SSH could not verify the host key. Verify it before retrying.");
                if (!local
                        && (diagnostic.contains("permission denied (")
                                || diagnostic.contains("could not resolve hostname")
                                || process.exitValue() == 255))
                    throw new IOException("SSH connection failed. Check the host, account and SSH key.");
                if (diagnostic.contains("permission denied")
                        && (diagnostic.contains("docker") || diagnostic.contains("while trying to connect")))
                    throw new IOException("Docker denied permission. Check your access to this context.");
                if (diagnostic.contains("docker: command not found") || diagnostic.contains("docker: not found"))
                    throw new IOException(
                            local ? "Docker is missing from PATH." : "Docker is missing from the remote PATH.");
                if (diagnostic.contains("cannot connect to the docker daemon at unix:"))
                    throw new IOException("Docker daemon unavailable. Check the selected socket or Desktop context.");
                throw new IOException(failure);
            }
            return text.split("\\R");
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("Timed out reading the source list.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) throw io;
            throw new IOException(failure);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}

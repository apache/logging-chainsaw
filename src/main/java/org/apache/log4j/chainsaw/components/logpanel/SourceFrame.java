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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class SourceFrame {
    final String type;
    final String method;
    final String file;
    final int line;

    private SourceFrame(String type, String method, String file, int line) {
        this.type = type;
        this.method = method;
        this.file = file;
        this.line = line;
    }

    static SourceFrame parse(String text) {
        String frame = text.strip();
        if (!frame.startsWith("at ")) return null;
        int open = frame.indexOf('(');
        int close = frame.indexOf(')', open);
        int start = Math.max(3, frame.lastIndexOf('/', open) + 1);
        int method = frame.lastIndexOf('.', open);
        if (method <= start || method + 1 >= open || close <= open) return null;
        String location = frame.substring(open + 1, close);
        int colon = location.lastIndexOf(':');
        int number = 0;
        if (colon > 0) {
            try {
                number = Math.max(0, Integer.parseInt(location.substring(colon + 1)));
                location = location.substring(0, colon);
            } catch (NumberFormatException ignored) {
                // Keep unrecognised locations available for copying.
            }
        }
        return new SourceFrame(frame.substring(start, method), frame.substring(method + 1, open), location, number);
    }

    private Path suffix() {
        int dot = type.lastIndexOf('.');
        if (!type.matches("[\\p{javaJavaIdentifierPart}.]+")
                || type.contains("..")
                || type.startsWith(".")
                || !file.matches("[\\p{javaJavaIdentifierPart}]+[.]java")) return null;
        return dot < 0 ? Path.of(file) : Path.of(type.substring(0, dot).replace('.', '/'), file);
    }

    List<Path> find(Path root) throws IOException {
        Path suffix = suffix();
        if (suffix == null) return List.of();
        Path base = root.toRealPath();
        try (var files = Files.find(base, 64, (path, attrs) -> attrs.isRegularFile() && path.endsWith(suffix))) {
            var matches = files.limit(101).sorted().collect(java.util.stream.Collectors.toList());
            if (matches.size() > 100) throw new IOException("Too many matches. Choose a smaller source folder.");
            return matches;
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
    }

    Path checkedFile(Path root, Path candidate) throws IOException {
        Path base = root.toRealPath();
        Path actual = candidate.toRealPath();
        Path suffix = suffix();
        if (suffix == null
                || !actual.startsWith(base)
                || !actual.endsWith(suffix)
                || !actual.equals(candidate)
                || !Files.isRegularFile(actual)) {
            throw new IOException("Choose a matching Java file inside the source folder.");
        }
        return actual;
    }

    String preview(Path root, Path candidate) throws IOException {
        int limit = 2 * 1024 * 1024;
        try (var input = Files.newInputStream(checkedFile(root, candidate), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(limit + 1);
            if (data.length > limit) throw new IOException("Source exceeds the 2 MiB preview limit.");
            return new String(data, java.nio.charset.StandardCharsets.UTF_8)
                    .replace("\r\n", "\n")
                    .replace('\r', '\n');
        }
    }

    static SourceFrame atCaret(javax.swing.JEditorPane pane) {
        var doc = pane.getDocument();
        var lines = doc.getDefaultRootElement();
        var row = lines.getElement(lines.getElementIndex(pane.getCaretPosition()));
        int start = row.getStartOffset();
        try {
            return parse(doc.getText(start, Math.min(doc.getLength(), row.getEndOffset()) - start));
        } catch (javax.swing.text.BadLocationException e) {
            return null;
        }
    }

    boolean selectLine(javax.swing.JTextArea preview) {
        var lines = preview.getDocument().getDefaultRootElement();
        if (line < 1 || line > lines.getElementCount()) return false;
        var row = lines.getElement(line - 1);
        if (row.getStartOffset() >= preview.getDocument().getLength()) return false;
        preview.select(row.getStartOffset(), row.getEndOffset() - 1);
        preview.getCaret().setSelectionVisible(true);
        return true;
    }

    List<String> command(Path launcher, Path root, Path candidate) throws IOException {
        String name = launcher.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".cmd") || name.endsWith(".bat")) {
            throw new IOException("Choose the IntelliJ executable instead of a batch file.");
        }
        if (line < 1 || preview(root, candidate).lines().limit(line).count() < line)
            throw new IOException("This source does not contain the requested line.");
        return List.of(
                launcher.toAbsolutePath().toString(),
                "--line",
                String.valueOf(line),
                checkedFile(root, candidate).toString());
    }

    // Best effort only. Do not run Git or follow metadata outside the selected checkout.
    static String revision(Path root) {
        try {
            Path git = root.toRealPath().resolve(".git");
            String head = readRef(git.resolve("HEAD"));
            if (head.startsWith("ref: refs/heads/") && !head.contains("..")) {
                head = readRef(git.resolve(head.substring(5)));
            }
            if (head.matches("[0-9a-f]{40}([0-9a-f]{24})?")) return head.substring(0, 12);
        } catch (IOException | java.nio.file.InvalidPathException ignored) {
            // A plain source folder, worktree or packed ref can still be previewed.
        }
        return "unknown";
    }

    private static String readRef(Path file) throws IOException {
        if (!file.equals(file.toRealPath()) || !Files.isRegularFile(file)) return "";
        try (var input = Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return new String(input.readNBytes(1024), java.nio.charset.StandardCharsets.UTF_8).strip();
        }
    }
}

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
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;

final class LazyLog {
    static final int PAGE = 64 * 1024;
    private final Path path;
    private final long size;
    private final BasicFileAttributes original;

    LazyLog(Path path) throws IOException {
        this.path = path;
        original = Files.readAttributes(path, BasicFileAttributes.class);
        if (!original.isRegularFile()) throw new IOException("Select a regular UTF-8 log file.");
        size = original.size();
    }

    long pages() {
        return size == 0 ? 1 : (size - 1) / PAGE + 1;
    }

    String read(long index) throws IOException {
        if (index < 0 || index >= pages()) throw new IndexOutOfBoundsException();
        checkFile();
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            long start = boundary(file, index);
            long end = boundary(file, index + 1);
            var bytes = new byte[(int) (end - start)];
            file.seek(start);
            file.readFully(bytes);
            checkFile();
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private void checkFile() throws IOException {
        var current = Files.readAttributes(path, BasicFileAttributes.class);
        if (current.size() != size
                || !original.lastModifiedTime().equals(current.lastModifiedTime())
                || !Objects.equals(original.fileKey(), current.fileKey())) {
            throw new IOException("The file changed. Reopen it or use Open and Follow.");
        }
    }

    // Both adjacent pages compute the same boundary, even when read in reverse.
    private long boundary(RandomAccessFile file, long page) throws IOException {
        if (page == 0) return 0;
        if (page == pages()) return size;
        long offset = page * PAGE;
        int window = 4096;
        byte[] bytes = new byte[window + 1];
        file.seek(offset - window);
        file.readFully(bytes);
        for (int i = window - 1; i >= 0; i--) {
            if (bytes[i] == 10) return offset - window + i + 1;
        }
        // Split exceptionally long lines only between complete characters.
        int i = window;
        while (i > window - 3 && (bytes[i] & 0xc0) == 0x80) i--;
        if (bytes[i] == 10 && bytes[i - 1] == 13) i--;
        return offset - window + i;
    }
}

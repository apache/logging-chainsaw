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
package org.apache.log4j.chainsaw.source;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Objects;

/** Reads a snapshot or follows the file at a path across appends and rotation. */
final class LogFileReader {
    private final Path path;
    private long position;
    private Object fileKey;
    private boolean opened;
    private FileTime modified;
    private final byte[] tail = new byte[4096];
    private final ByteBuffer check = ByteBuffer.allocate(tail.length);

    LogFileReader(Path path) {
        this.path = path;
    }

    void readAvailable(TextLogSource.Lines lines) throws IOException, InterruptedException {
        try {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attributes.isRegularFile()) {
                throw new IOException("Select a regular log file.");
            }
            if (opened && (!Objects.equals(fileKey, attributes.fileKey()) || attributes.size() < position)) {
                lines.discardPartialLine();
                position = 0;
            }
            if (attributes.size() == position
                    && opened
                    && attributes.lastModifiedTime().equals(modified)) {
                return;
            }
            try (SeekableByteChannel channel = Files.newByteChannel(path)) {
                fileKey = attributes.fileKey();
                opened = true;
                modified = attributes.lastModifiedTime();
                // A writer can truncate and refill the same file between polls.
                if (position > 0 && !matchesTail(channel)) {
                    lines.discardPartialLine();
                    position = 0;
                }
                channel.position(position);
                // Each read yields to Swing. Bound both the read size and the event count per batch.
                ByteBuffer buffer = ByteBuffer.allocate((int) Math.min(2 * 1024 * 1024, attributes.size() - position));
                while (position < attributes.size()) {
                    buffer.clear();
                    buffer.limit((int) Math.min(buffer.capacity(), attributes.size() - position));
                    int count = channel.read(buffer);
                    if (count < 0) {
                        break;
                    }
                    rememberTail(buffer.array(), count);
                    position += count;
                    lines.accept(buffer.array(), count);
                }
            }
        } catch (NoSuchFileException e) {
            if (!opened) {
                throw e;
            }
            // The writer can rename the old file before it creates the new one.
            position = 0;
            lines.discardPartialLine();
        }
    }

    private boolean matchesTail(SeekableByteChannel channel) throws IOException {
        int length = (int) Math.min(position, tail.length);
        channel.position(position - length);
        check.clear().limit(length);
        while (check.hasRemaining()) {
            if (channel.read(check) < 0) return false;
        }
        return java.util.Arrays.equals(tail, 0, length, check.array(), 0, length);
    }

    private void rememberTail(byte[] bytes, int count) {
        int copied = Math.min(count, tail.length);
        int previous = (int) Math.min(position, tail.length);
        int keep = Math.min(previous, tail.length - copied);
        System.arraycopy(tail, previous - keep, tail, 0, keep);
        System.arraycopy(bytes, count - copied, tail, keep, copied);
    }
}

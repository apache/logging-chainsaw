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

import java.io.IOException;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LazyLogTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void readsFirstAndLastPagesWithoutLoadingTheMiddle() throws IOException {
        var path = folder.newFile().toPath();
        try (var file = new java.io.RandomAccessFile(path.toFile(), "rw")) {
            file.writeBytes("first\n");
            file.seek(256L * 1024 * 1024);
            file.writeBytes("last");
        }
        var log = new LazyLog(path);
        assertTrue(log.read(0).startsWith("first\n"));
        assertTrue(log.read(log.pages() - 1).endsWith("last"));
        assertThrows(IndexOutOfBoundsException.class, () -> log.read(log.pages()));
    }

    @Test
    public void preservesUtf8AndKeepsShortLinesTogether() throws IOException {
        var path = folder.newFile().toPath();
        String prefix = "a".repeat(LazyLog.PAGE - 5) + "\r\n";
        String text = prefix + "ab🚀\r\n" + "界".repeat(90000) + "no newline";
        Files.writeString(path, text);
        var log = new LazyLog(path);
        assertEquals(prefix.length(), log.read(0).length());
        var result = new StringBuilder();
        for (long i = 0; i < log.pages(); i++) result.append(log.read(i));
        assertEquals(text, result.toString());
    }

    @Test
    public void emptyFileHasOnePageAndChangesRequireReopening() throws IOException {
        var path = folder.newFile().toPath();
        var log = new LazyLog(path);
        assertEquals(1, log.pages());
        assertEquals("", log.read(0));
        Files.writeString(path, "new contents");
        assertThrows(IOException.class, () -> log.read(0));
    }
}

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

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class Log4jConfigurationTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    private Path config(String extension, String text) throws IOException {
        return Files.writeString(home.newFile("log4j2." + extension).toPath(), text);
    }

    @Test
    public void listsOnlySupportedOutputsWithoutStartingThem() throws Exception {
        Path output = home.getRoot().toPath().resolve("never-open.log");
        var file = config(
                "xml",
                """
                <Configuration>
                  <Properties>
                    <Property name="clock">%d{HH:mm:ss}</Property>
                    <Property name="line">${clock} %level %logger - %msg%n</Property>
                    <Property name="password">private-value</Property>
                  </Properties>
                  <Appenders>
                    <Console name="screen"><PatternLayout pattern="${line}"/></Console>
                    <RollingFile name="archive" fileName="OUTPUT"><JsonTemplateLayout/></RollingFile>
                    <Socket name="ignored" host="invalid"><JsonLayout/></Socket>
                  </Appenders>
                </Configuration>
                """
                        .replace("OUTPUT", output.toString()));
        var options = JavaLayoutConfiguration.read(file);
        assertEquals(2, options.size());
        var first = options.getFirst();
        assertEquals("screen", first.name());
        assertEquals("Console", first.type());
        assertEquals("%d{HH:mm:ss} %level %logger - %msg%n", first.pattern());
        assertTrue(JavaLayout.compile(JavaLayout.Dialect.LOG4J2, first.pattern())
                .preview("10:11:12 WARN app - timeout")
                .contains("timeout"));
        assertTrue(options.getLast().json());
        assertEquals("RollingFile", options.getLast().type());
        assertFalse(options.toString().contains("private-value"));
        assertFalse(Files.exists(output));
    }

    @Test
    public void blocksCyclesLookupsAndSensitivePropertiesIndividually() throws Exception {
        var file = config(
                "properties",
                """
                property.a=${b}
                property.b=${a}
                property.password=private-value
                appender.a.type=File
                appender.a.name=local
                appender.a.layout.type=PatternLayout
                appender.a.layout.pattern=${a}
                appender.b.type=Console
                appender.b.layout.type=PatternLayout
                appender.b.layout.pattern=${env:HOME}
                appender.c.type=Console
                appender.c.layout.type=PatternLayout
                appender.c.layout.pattern=${password}
                appender.d.type=File
                appender.d.layout.type=JsonLayout
                """);
        var options = JavaLayoutConfiguration.read(file);
        assertEquals(4, options.size());
        for (var option : options.subList(0, 3)) {
            assertFalse(option.problem().isEmpty());
            assertTrue(option.pattern().isEmpty());
        }
        assertFalse(options.toString().contains("private-value"));
        assertTrue(options.getLast().json());
    }

    @Test
    public void rejectsExternalEntitiesAndNeverExpandsIncludes() throws Exception {
        Path other = config("txt", "<Console name='outside'><JsonLayout/></Console>");
        var file = config(
                "xml",
                """
                <!DOCTYPE Configuration [<!ENTITY x SYSTEM "URL">]>
                <Configuration><Appenders>&x;</Appenders></Configuration>
                """
                        .replace("URL", other.toUri().toString()));
        assertThrows(IOException.class, () -> JavaLayoutConfiguration.read(file));
        Files.writeString(
                file,
                """
                <Configuration xmlns:xi="http://www.w3.org/2001/XInclude">
                  <Appenders><xi:include href="URL"/></Appenders>
                </Configuration>
                """
                        .replace("URL", other.toUri().toString()));
        assertTrue(JavaLayoutConfiguration.read(file).isEmpty());
    }

    @Test
    public void refusesOversizedExpansionAndKeepsLiteralCredentialsOutOfPreview() throws Exception {
        var file = config(
                "properties",
                """
                property.part=%d{HH:mm:ss} %level %logger - %msg%n
                appender.console.type=Console
                appender.console.layout.type=PatternLayout
                appender.console.layout.pattern=password=private-value ${part}
                appender.file.type=File
                appender.file.layout.type=PatternLayout
                appender.file.layout.pattern=${part}
                """);
        var outputs = JavaLayoutConfiguration.read(file);
        assertTrue(outputs.getFirst().pattern().isEmpty());
        assertFalse(outputs.getFirst().problem().isBlank());
        assertTrue(outputs.getLast().pattern().startsWith("%d"));
        Files.writeString(file, Files.readString(file).replace("property.part=", "property.part=" + "a".repeat(1025)));
        assertFalse(JavaLayoutConfiguration.read(file).getLast().problem().isBlank());
        Files.writeString(file, "x".repeat(1024 * 1024 + 1));
        assertThrows(IOException.class, () -> JavaLayoutConfiguration.read(file));
    }

    @Test
    public void identifiesMissingPropertiesAndReadsNestedPatternText() throws Exception {
        var file = config(
                "xml",
                """
                <Configuration><Appenders>
                  <File name="audit"><PatternLayout pattern="${missing.format}"/></File>
                  <Console name="out"><PatternLayout><Pattern>%d{HH:mm:ss} %p %c - %m%n</Pattern></PatternLayout></Console>
                </Appenders></Configuration>
                """);
        var outputs = JavaLayoutConfiguration.read(file);
        assertTrue(outputs.getFirst().problem().contains("missing.format"));
        assertEquals("%d{HH:mm:ss} %p %c - %m%n", outputs.getLast().pattern());
    }
}

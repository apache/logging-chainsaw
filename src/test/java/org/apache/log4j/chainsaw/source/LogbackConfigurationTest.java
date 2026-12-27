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

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LogbackConfigurationTest {
    @Rule
    public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void preservesProfileChoicesAndParsesBothLogbackOutputs() throws Exception {
        Path config = Files.writeString(
                home.newFile("logback-spring.xml").toPath(),
                """
                <configuration>
                  <property name="clock" value="%d{HH:mm:ss.SSS}"/>
                  <springProfile name="dev">
                    <appender name="APP" class="ch.qos.logback.core.ConsoleAppender">
                      <encoder><pattern>${clock} %level %logger | %mdc{request} - %msg%n</pattern></encoder>
                    </appender>
                  </springProfile>
                  <springProfile name="prod">
                    <variable name="clock" value="%d{HH:mm:ss}"/>
                    <appender name="APP" class="ch.qos.logback.core.rolling.RollingFileAppender">
                      <encoder class="ch.qos.logback.classic.encoder.PatternLayoutEncoder">
                        <pattern>${clock} [%level] %logger : %msg%n</pattern>
                      </encoder>
                    </appender>
                  </springProfile>
                </configuration>
                """);
        var outputs = JavaLayoutConfiguration.read(config);
        assertEquals(2, outputs.size());
        assertEquals("Console", outputs.getFirst().type());
        assertEquals("RollingFile", outputs.getLast().type());
        for (var output : outputs) {
            assertEquals("APP", output.name());
            assertEquals(JavaLayout.Dialect.LOGBACK, output.dialect());
            assertTrue(output.toString().contains(output.profile()));
            assertEquals("", output.problem());
            var layout = JavaLayout.compile(output.dialect(), output.pattern());
            var parser = new TextLogParser("test", layout);
            var events = new java.util.ArrayList<org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent>();
            // Logback 1.5.18 generated these lines from one exception and two patterns.
            try (var sample = getClass().getResourceAsStream("logback-" + output.profile() + ".log")) {
                var lines = new String(sample.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                lines.lines().forEach(line -> parser.accept(line, events));
            }
            parser.finish(events);
            assertEquals(1, events.size());
            var event = events.getFirst();
            assertEquals("orders.Store", event.m_logger);
            assertTrue(event.getMessageBody().contains("Caused by: java.lang.IllegalStateException: offline"));
            if ("dev".equals(output.profile())) assertEquals("abc", event.m_mdc.get("request"));
        }
    }

    @Test
    public void reportsInertIncludesAndUnsupportedPatternsWithoutLoadingClasses() throws Exception {
        Path config = Files.writeString(
                home.newFile("logback.xml").toPath(),
                """
                <configuration>
                  <include file="missing.xml"/>
                  <conversionRule conversionWord="custom" class="not.loaded.Converter"/>
                  <appender name="A" class="ch.qos.logback.core.FileAppender">
                    <encoder class="not.loaded.Encoder"><pattern>%d %p %c - %m%n</pattern></encoder>
                  </appender>
                  <appender name="B" class="ch.qos.logback.core.ConsoleAppender">
                    <encoder><pattern>%d %p %logger{20} - %msg%n</pattern></encoder>
                  </appender>
                  <appender name="C" class="ch.qos.logback.core.ConsoleAppender">
                    <encoder><pattern>%d %p %c %custom - %m%n</pattern></encoder>
                  </appender>
                  <appender name="D" class="ch.qos.logback.core.ConsoleAppender">
                    <encoder><pattern>%d %p %c - %m%n</pattern></encoder>
                  </appender>
                </configuration>
                """);
        var outputs = JavaLayoutConfiguration.read(config);
        assertTrue(outputs.stream().anyMatch(o -> o.problem().contains("include")));
        assertTrue(outputs.stream().anyMatch(o -> o.problem().contains("Unsupported encoder")));
        assertTrue(outputs.stream().anyMatch(o -> o.problem().contains("abbreviated")));
        assertTrue(outputs.stream().anyMatch(o -> o.problem().contains("%custom")));
        assertEquals("", outputs.getLast().problem());
        assertEquals("D", outputs.getLast().name());
    }

    @Test
    public void isolatesProfileVariablesAndBlocksExternalValues() throws Exception {
        Path config = Files.writeString(
                home.newFile("logback-spring.xml").toPath(),
                """
                <configuration>
                  <springProfile name="dev">
                    <property name="layout" value="%d %level %logger - %msg%n"/>
                  </springProfile>
                  <springProfile name="prod">
                    <appender name="prod" class="ch.qos.logback.core.ConsoleAppender">
                      <encoder><pattern>${layout}</pattern></encoder>
                    </appender>
                  </springProfile>
                  <appender name="other" class="ch.qos.logback.core.ConsoleAppender">
                    <encoder><pattern>${HOME}</pattern></encoder>
                  </appender>
                </configuration>
                """);
        var outputs = JavaLayoutConfiguration.read(config);
        assertEquals(2, outputs.size());
        for (var output : outputs) assertTrue(output.problem().startsWith("Unresolved property"));
    }

    @Test
    public void preservesAlternativePatternsInsideAnEncoder() throws Exception {
        Path config = Files.writeString(
                home.newFile("logback-spring.xml").toPath(),
                """
                <configuration>
                  <appender name="console" class="ch.qos.logback.core.ConsoleAppender">
                    <encoder>
                      <springProfile name="dev"><pattern>%d %p %c - %m%n</pattern></springProfile>
                      <springProfile name="!dev"><pattern>%d [%p] %c - %m%n</pattern></springProfile>
                    </encoder>
                  </appender>
                </configuration>
                """);
        var outputs = JavaLayoutConfiguration.read(config);
        assertEquals(2, outputs.size());
        assertEquals("dev", outputs.getFirst().profile());
        assertEquals("!dev", outputs.getLast().profile());
        assertEquals("%d [%p] %c - %m%n", outputs.getLast().pattern());
    }
}

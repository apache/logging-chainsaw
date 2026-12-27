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

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.LocationInfo;
import org.apache.log4j.xml.XMLDecoder;

final class EventFile {
    private EventFile() {}

    interface WriteAction {
        void write(OutputStream out) throws IOException;
    }

    static void save(Path destination, List<ChainsawLoggingEvent> events) throws IOException {
        replace(destination, out -> writeXml(out, events));
    }

    static void replace(Path destination, WriteAction action) throws IOException {
        boolean zip =
                destination.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip");
        Path temp = Files.createTempFile(destination.toAbsolutePath().getParent(), ".chainsaw-", zip ? ".zip" : ".xml");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp))) {
                if (zip) {
                    try (ZipOutputStream archive = new ZipOutputStream(out)) {
                        archive.putNextEntry(new ZipEntry("events.xml"));
                        action.write(archive);
                    }
                } else {
                    action.write(out);
                }
            }
            // Validate the completed snapshot before replacing an existing file.
            new XMLDecoder().decode(temp.toUri().toURL());
            Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void writeText(XMLStreamWriter xml, String text) throws XMLStreamException {
        // XML parsers normalise literal CR and CRLF to LF.
        int start = 0;
        for (int cr = text.indexOf('\r'); cr >= 0; cr = text.indexOf('\r', start)) {
            xml.writeCharacters(text.substring(start, cr));
            xml.writeEntityRef("#13");
            start = cr + 1;
        }
        xml.writeCharacters(text.substring(start));
    }

    private static void writeXml(OutputStream out, List<ChainsawLoggingEvent> events) throws IOException {
        try {
            XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(out, "UTF-8");
            xml.writeStartDocument("UTF-8", "1.0");
            xml.writeStartElement("log4j:eventSet");
            xml.writeNamespace("log4j", "http://jakarta.apache.org/log4j/");
            for (ChainsawLoggingEvent event : events) {
                xml.writeStartElement("log4j:event");
                xml.writeAttribute("timestamp", Long.toString(event.m_timestamp.toEpochMilli()));
                if (event.timeOrigin != ChainsawLoggingEvent.TimeOrigin.RECORDED)
                    xml.writeAttribute("chainsawTimeOrigin", event.timeOrigin.name());
                xml.writeAttribute("nanoOfMilli", Integer.toString(event.m_timestamp.getNano() % 1000000));
                String source = event.getProperty("SOURCE");
                if (source != null) {
                    xml.writeAttribute("chainsawSource", source);
                }
                if (event.m_mdc != null) xml.writeAttribute("chainsawContextOrigin", event.contextOrigin);
                xml.writeAttribute("logger", event.m_logger == null ? "" : event.m_logger);
                xml.writeAttribute("thread", event.m_threadName == null ? "" : event.m_threadName);
                xml.writeAttribute("level", event.m_level.name());
                xml.writeStartElement("log4j:message");
                writeText(xml, event.m_message == null ? "" : event.m_message);
                xml.writeEndElement();
                for (String item : event.contextStack) {
                    xml.writeStartElement("log4j:contextStackItem");
                    writeText(xml, item);
                    xml.writeEndElement();
                }
                if (event.m_ndc != null) {
                    xml.writeStartElement("log4j:NDC");
                    writeText(xml, event.m_ndc);
                    xml.writeEndElement();
                }
                if (event.m_mdc != null) {
                    xml.writeStartElement("log4j:MDC");
                    for (Map.Entry<String, String> entry : event.m_mdc.entrySet()) {
                        xml.writeEmptyElement("log4j:data");
                        xml.writeAttribute("name", entry.getKey());
                        xml.writeAttribute("value", entry.getValue());
                    }
                    xml.writeEndElement();
                }
                LocationInfo location = event.m_locationInfo;
                if (location != null) {
                    xml.writeEmptyElement("log4j:locationInfo");
                    xml.writeAttribute("class", location.className);
                    xml.writeAttribute("method", location.methodName);
                    xml.writeAttribute("file", location.fileName);
                    xml.writeAttribute("line", Integer.toString(location.lineNumber));
                }
                xml.writeEndElement();
            }
            xml.writeEndElement();
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException ex) {
            throw new IOException("Cannot encode log events.", ex);
        }
    }
}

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
package org.apache.log4j.xml;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.awt.*;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Locale;
import java.util.Map;
import java.util.Vector;
import java.util.zip.ZipInputStream;
import javax.swing.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEventBuilder;
import org.apache.log4j.chainsaw.logevents.LocationInfo;
import org.apache.log4j.spi.Decoder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Decodes Logging Events in XML formated into elements that are used by
 * Chainsaw.
 * <p>
 * Reads Log4j event fragments or a complete eventSet with an optional XML declaration.
 * <p>
 * NOTE:  Only a single LoggingEvent is returned from the decode method
 * even though the DTD supports multiple events nested in an eventSet.
 * <p>
 * NOTE: This class has been created on the assumption that all XML log files
 * are encoded in UTF-8. There is no current support for any other
 * encoding format at this time.
 *
 * @author Scott Deboy (sdeboy@apache.org)
 * @author Paul Smith (psmith@apache.org)
 */
public class XMLDecoder implements Decoder {
    private static final Logger logger = LogManager.getLogger(XMLDecoder.class);

    private static final String ENCODING = "UTF-8";

    /**
     * Document prolog.
     */
    private static final String BEGINPART = "<?xml version=\"1.0\" encoding=\"" + ENCODING + "\" ?>"
            + "<log4j:eventSet version=\"1.2\" "
            + "xmlns:log4j=\"http://jakarta.apache.org/log4j/\">";
    /**
     * Document close.
     */
    private static final String ENDPART = "</log4j:eventSet>";
    /**
     * Record end.
     */
    private static final String RECORD_END = "</log4j:event>";

    /**
     * Document builder.
     */
    private DocumentBuilder docBuilder;
    /**
     * Additional properties.
     */
    private Map additionalProperties = new HashMap();
    /**
     * Partial event.
     */
    private String partialEvent;
    /**
     * Owner.
     */
    private Component owner = null;

    private final ChainsawLoggingEventBuilder builder = new ChainsawLoggingEventBuilder();

    /**
     * Create new instance.
     *
     * @param o owner
     */
    public XMLDecoder(final Component o) {
        this();
        this.owner = o;
    }

    /**
     * Create new instance.
     */
    public XMLDecoder() {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        try {
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setValidating(false);
            docBuilder = dbf.newDocumentBuilder();
            //            docBuilder.setErrorHandler(new SAXErrorHandler());
            docBuilder.setEntityResolver(new Log4jEntityResolver());
        } catch (ParserConfigurationException pce) {
            logger.error(pce, pce);
        }
    }

    /**
     * Sets an additionalProperty map, where each Key/Value pair is
     * automatically added to each LoggingEvent as it is decoded.
     * <p>
     * This is useful, say, to include the source file name of the Logging events
     *
     * @param properties additional properties
     */
    public void setAdditionalProperties(final Map properties) {
        this.additionalProperties = properties;
    }

    /**
     * Converts the LoggingEvent data in XML string format into an actual
     * XML Document class instance.
     *
     * @param data XML fragment
     * @return dom document
     */
    @SuppressFBWarnings // applied security practices
    private Document parse(final String data) {
        if (docBuilder == null || data == null) {
            return null;
        }
        Document document = null;

        try {
            String body = data.replaceFirst("^\\uFEFF?\\s*<\\?xml\\s+[^?]*\\?>", "");
            String buf = BEGINPART + body + ENDPART;
            InputSource inputSource = new InputSource(new StringReader(buf));
            document = docBuilder.parse(inputSource);
        } catch (Exception e) {
            logger.error(e, e);
        }

        return document;
    }

    /**
     * Decodes a File into a Vector of LoggingEvents.
     *
     * @param url the url of a file containing events to decode
     * @return Vector of LoggingEvents
     * @throws IOException if IO error during processing.
     */
    @SuppressFBWarnings // TODO: loading files like this is dangerous - at least in web. see if we can do better
    public Vector<ChainsawLoggingEvent> decode(final URL url) throws IOException {
        try (InputStream raw = url.openStream();
                InputStream input =
                        owner == null ? raw : new ProgressMonitorInputStream(owner, "Loading " + url, raw)) {
            if (url.getPath().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                try (ZipInputStream zip = new ZipInputStream(input)) {
                    if (zip.getNextEntry() == null) {
                        throw new IOException("The ZIP archive contains no entries.");
                    }
                    Vector<ChainsawLoggingEvent> events = readSnapshot(zip);
                    if (zip.getNextEntry() != null) {
                        throw new IOException("Select a ZIP archive containing one XML file.");
                    }
                    return events;
                }
            }
            return readSnapshot(input);
        }
    }

    private Vector<ChainsawLoggingEvent> readSnapshot(InputStream input) throws IOException {
        // Bound the expanded XML before constructing the DOM.
        int limit = 16 * 1024 * 1024;
        byte[] bytes = input.readNBytes(limit + 1);
        if (bytes.length > limit) {
            throw new IOException("The XML snapshot exceeds 16 MiB.");
        }
        String text = StandardCharsets.UTF_8
                .newDecoder()
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString();
        Document document = parse(text);
        if (document == null) {
            throw new IOException("Invalid Log4j XML.");
        }
        try {
            Vector<ChainsawLoggingEvent> events = decodeEvents(document);
            if (events.isEmpty()) {
                throw new IOException("No Log4j events found.");
            }
            return events;
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new IOException("Invalid Log4j event fields.", ex);
        }
    }

    /**
     * Decodes a String representing a number of events into a
     * Vector of LoggingEvents.
     *
     * @param document to decode events from
     * @return Vector of LoggingEvents
     */
    public Vector<ChainsawLoggingEvent> decodeEvents(final String document) {
        if (document == null || document.isEmpty()) {
            return null;
        }
        String input = partialEvent == null ? document : partialEvent + document;
        partialEvent = null;
        if (!input.stripTrailing().endsWith(ENDPART)) {
            // A stream may split an event, including its closing tag, across reads.
            int last = input.lastIndexOf(RECORD_END);
            if (last < 0) {
                partialEvent = input;
                return null;
            }
            int end = last + RECORD_END.length();
            partialEvent = end == input.length() ? null : input.substring(end);
            input = input.substring(0, end);
        }
        Document doc = parse(input);
        return doc == null ? null : decodeEvents(doc);
    }

    /**
     * Converts the string data into an XML Document, and then soaks out the
     * relevant bits to form a new LoggingEvent instance which can be used
     * by any Log4j element locally.
     *
     * @param data XML fragment
     * @return a single LoggingEvent or null
     */
    public ChainsawLoggingEvent decode(final String data) {
        Document document = parse(data);

        if (document == null) {
            return null;
        }

        Vector<ChainsawLoggingEvent> events = decodeEvents(document);

        if (!events.isEmpty()) {
            return events.firstElement();
        }

        return null;
    }

    /**
     * Given a Document, converts the XML into a Vector of LoggingEvents.
     *
     * @param document XML document
     * @return Vector of LoggingEvents
     */
    private Vector<ChainsawLoggingEvent> decodeEvents(final Document document) {
        return decodeEventSet(document.getDocumentElement());
    }

    private Vector<ChainsawLoggingEvent> decodeEventSet(Node eventSet) {
        Vector<ChainsawLoggingEvent> events = new Vector<>();

        String logger;
        long timeStamp;
        String level;
        String threadName;
        String message = null;
        String ndc = null;
        String exception = null;
        String className = null;
        String methodName = null;
        String fileName = null;
        String lineNumber = null;
        Hashtable properties = null;

        NodeList eventList = eventSet.getChildNodes();

        for (int eventIndex = 0; eventIndex < eventList.getLength(); eventIndex++) {
            Node eventNode = eventList.item(eventIndex);
            if ("log4j:eventSet".equals(eventNode.getNodeName())
                    && eventSet == eventSet.getOwnerDocument().getDocumentElement()) {
                events.addAll(decodeEventSet(eventNode));
                continue;
            }
            if (eventNode.getNodeType() == Node.TEXT_NODE
                    && !eventNode.getNodeValue().isBlank()) {
                throw new IllegalArgumentException("Unexpected text outside a log event.");
            }
            if (eventNode.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            if (!"log4j:event".equals(eventNode.getNodeName())) {
                throw new IllegalArgumentException("Expected a Log4j event.");
            }
            logger = eventNode.getAttributes().getNamedItem("logger").getNodeValue();
            timeStamp = Long.parseLong(
                    eventNode.getAttributes().getNamedItem("timestamp").getNodeValue());
            level = eventNode.getAttributes().getNamedItem("level").getNodeValue();
            threadName = eventNode.getAttributes().getNamedItem("thread").getNodeValue();

            NodeList list = eventNode.getChildNodes();
            int listLength = list.getLength();

            if (listLength == 0) {
                throw new IllegalArgumentException("Empty Log4j event.");
            }

            java.util.List<String> contextStack = new java.util.ArrayList<>();
            for (int y = 0; y < listLength; y++) {
                String tagName = list.item(y).getNodeName();

                if (tagName.equalsIgnoreCase("log4j:message")) {
                    message = getCData(list.item(y));
                }

                if (tagName.equalsIgnoreCase("log4j:contextStackItem")) {
                    contextStack.add(getCData(list.item(y)));
                }
                if (tagName.equalsIgnoreCase("log4j:NDC")) {
                    ndc = getCData(list.item(y));
                }
                // still support receiving of MDC and convert to properties
                if (tagName.equalsIgnoreCase("log4j:MDC")) {
                    properties = new Hashtable();
                    NodeList propertyList = list.item(y).getChildNodes();
                    int propertyLength = propertyList.getLength();

                    for (int i = 0; i < propertyLength; i++) {
                        String propertyTag = propertyList.item(i).getNodeName();

                        if (propertyTag.equalsIgnoreCase("log4j:data")) {
                            Node property = propertyList.item(i);
                            String name = property.getAttributes()
                                    .getNamedItem("name")
                                    .getNodeValue();
                            String value = property.getAttributes()
                                    .getNamedItem("value")
                                    .getNodeValue();
                            properties.put(name, value);
                        }
                    }
                }

                if (tagName.equalsIgnoreCase("log4j:throwable")) {
                    String exceptionString = getCData(list.item(y));
                    if (exceptionString != null && !exceptionString.trim().isEmpty()) {
                        exception = exceptionString;
                    }
                }

                if (tagName.equalsIgnoreCase("log4j:locationinfo")) {
                    className =
                            list.item(y).getAttributes().getNamedItem("class").getNodeValue();
                    methodName =
                            list.item(y).getAttributes().getNamedItem("method").getNodeValue();
                    fileName = list.item(y).getAttributes().getNamedItem("file").getNodeValue();
                    lineNumber =
                            list.item(y).getAttributes().getNamedItem("line").getNodeValue();
                }

                if (tagName.equalsIgnoreCase("log4j:properties")) {
                    if (properties == null) {
                        properties = new Hashtable();
                    }
                    NodeList propertyList = list.item(y).getChildNodes();
                    int propertyLength = propertyList.getLength();

                    for (int i = 0; i < propertyLength; i++) {
                        String propertyTag = propertyList.item(i).getNodeName();

                        if (propertyTag.equalsIgnoreCase("log4j:data")) {
                            Node property = propertyList.item(i);
                            String name = property.getAttributes()
                                    .getNamedItem("name")
                                    .getNodeValue();
                            String value = property.getAttributes()
                                    .getNamedItem("value")
                                    .getNodeValue();
                            properties.put(name, value);
                        }
                    }
                }

                /**
                 * We add all the additional properties to the properties
                 * hashtable. Override properties that already exist
                 */
                if (additionalProperties.size() > 0) {
                    if (properties == null) {
                        properties = new Hashtable(additionalProperties);
                    }
                    for (Object o : additionalProperties.entrySet()) {
                        Map.Entry e = (Map.Entry) o;
                        properties.put(e.getKey(), e.getValue());
                    }
                }
            }

            LocationInfo info;
            if ((fileName != null) || (className != null) || (methodName != null) || (lineNumber != null)) {
                info = new LocationInfo(fileName, className, methodName, Integer.parseInt(lineNumber));
            } else {
                info = null;
            }
            if (exception != null) {
                message = message == null ? exception : message + "\n" + exception;
            }
            Instant timestamp = Instant.ofEpochMilli(timeStamp);
            Node nanos = eventNode.getAttributes().getNamedItem("nanoOfMilli");
            if (nanos != null) {
                timestamp = timestamp.plusNanos(Integer.parseInt(nanos.getNodeValue()));
            }

            Node timeOrigin = eventNode.getAttributes().getNamedItem("chainsawTimeOrigin");
            builder.clear();
            builder.setLogger(logger)
                    .setTimestamp(
                            timestamp,
                            timeOrigin == null
                                    ? ChainsawLoggingEvent.TimeOrigin.RECORDED
                                    : ChainsawLoggingEvent.TimeOrigin.valueOf(timeOrigin.getNodeValue()))
                    .setLevelFromString(level)
                    .setMessage(message)
                    .setThreadName(threadName)
                    .setContextStack(contextStack)
                    .setMDC(properties)
                    .setNDC(ndc)
                    .setLocationInfo(info);

            Node origin = eventNode.getAttributes().getNamedItem("chainsawContextOrigin");
            if (origin != null) builder.setContextOrigin(origin.getNodeValue());
            ChainsawLoggingEvent event = builder.create();
            Node source = eventNode.getAttributes().getNamedItem("chainsawSource");
            if (source != null) {
                event.setProperty("SOURCE", source.getNodeValue());
            }
            events.add(event);

            message = null;
            ndc = null;
            exception = null;
            className = null;
            methodName = null;
            fileName = null;
            lineNumber = null;
            properties = null;
        }

        return events;
    }

    /**
     * Get contents of CDATASection.
     *
     * @param node CDATASection
     * @return text content of all text or CDATA children of node.
     */
    private String getCData(final Node node) {
        StringBuilder cDataBuilder = new StringBuilder();
        NodeList nodeList = node.getChildNodes();

        for (int x = 0; x < nodeList.getLength(); x++) {
            Node innerNode = nodeList.item(x);

            if ((innerNode.getNodeType() == Node.TEXT_NODE) || (innerNode.getNodeType() == Node.CDATA_SECTION_NODE)) {
                cDataBuilder.append(innerNode.getNodeValue());
            }
        }

        return cDataBuilder.toString();
    }
}

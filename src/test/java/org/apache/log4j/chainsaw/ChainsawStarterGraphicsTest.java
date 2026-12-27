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
package org.apache.log4j.chainsaw;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Properties;
import org.junit.Test;

public class ChainsawStarterGraphicsTest {
    @Test
    public void preservesJvmSettingsUnlessEnabled() {
        Properties settings = new Properties();
        ChainsawStarter.configureGraphics(null, settings);
        assertTrue(settings.isEmpty());
        settings.setProperty("sun.java2d.metal", "true");
        ChainsawStarter.configureGraphics("false", settings);
        assertEquals(1, settings.size());
        assertEquals("true", settings.getProperty("sun.java2d.metal"));
    }

    @Test
    public void requestsOpenGlWhenEnabled() {
        Properties settings = new Properties();
        ChainsawStarter.configureGraphics("true", settings);
        assertEquals("true", settings.getProperty("sun.java2d.opengl"));
        assertEquals("false", settings.getProperty("sun.java2d.metal"));
    }
}

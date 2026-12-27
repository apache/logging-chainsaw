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

import java.nio.file.Path;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.Test;

public class RemoteHostTest {
    @Test
    public void changingHostOrSourceClearsDiscoveredItems() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var panel = new SshSources(null);
            panel.host.setText("test");
            assertFalse(panel.follow.isEnabled());
            panel.showItems(List.of("orders.service", "api.service"));
            panel.search.setText("api");
            assertEquals("api.service", panel.items.getSelectedValue());
            assertTrue(panel.follow.isEnabled());
            panel.host.setText("another");
            assertFalse(panel.follow.isEnabled());
            assertTrue(panel.items.getModel().getSize() == 0);
            panel.mode.setSelectedItem(SshSources.Mode.FILE);
            panel.path.setText("/var/log/test file");
            assertTrue(panel.follow.isEnabled());
            panel.mode.setSelectedItem(SshSources.Mode.DOCKER);
            assertFalse(panel.follow.isEnabled());
            panel.mode.setSelectedItem(SshSources.Mode.KERNEL);
            assertTrue(panel.follow.isEnabled());
        });
    }

    @Test
    public void treatsPathsAndUnitNamesAsData() {
        assertEquals("tail -n 250 -F -- '/tmp/a '\\''$(id).log'", RemoteHost.tail("/tmp/a '$(id).log"));
        assertThrows(IllegalArgumentException.class, () -> RemoteHost.tail("-f"));
        assertThrows(IllegalArgumentException.class, () -> RemoteHost.tail("/tmp/x\ny"));
        assertThrows(IllegalArgumentException.class, () -> RemoteHost.journal(false, "x;id.service"));
        assertTrue(RemoteHost.journal(true, "agent-control.service").contains("--user"));
        assertTrue(RemoteHost.journal(false, "api@1.service").contains(" -n 100 "));
        assertEquals(List.of("a.service", "b.service"), RemoteHost.units(new String[] {
            "b.service loaded active running B", "a.service loaded active running A", "junk"
        }));
    }

    @Test
    public void freshConnectionPreservesIdentityAndHostChecks() {
        var host = new RemoteHost("dev@work", Path.of("key file"));
        var args = host.command("docker ps").command();
        assertTrue(args.contains("StrictHostKeyChecking=yes"));
        assertTrue(args.contains("BatchMode=yes"));
        assertTrue(args.contains(Path.of("key file").toAbsolutePath().toString()));
        assertTrue(args.contains("ControlPath=none"));
        assertEquals("docker ps", args.getLast());
        assertNull(RemoteHost.fromEndpoint("tcp://host:123"));
        assertNull(RemoteHost.fromEndpoint("ssh://host/other/socket"));
        assertEquals("dev@work", RemoteHost.fromEndpoint("ssh://dev@work").host());
        assertThrows(IllegalArgumentException.class, () -> new RemoteHost("-oProxyCommand", null));
    }
}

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
import java.util.List;

/** A machine that can run the commands which list and follow logs. */
interface LogHost {
    ProcessBuilder command(String cmd);

    default List<String> services(boolean user) throws IOException, InterruptedException {
        String cmd = "systemctl " + (user ? "--user " : "")
                + "list-units --type=service --state=running --no-legend --no-pager --plain --full";
        return RemoteHost.units(
                SourceDiscovery.list(command(cmd), "Cannot list services. Check systemd and the account."));
    }
}

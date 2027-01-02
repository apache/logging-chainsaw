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

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.apache.log4j.chainsaw.source.TextLogSource;

/** Follow one CloudWatch log stream with the AWS CLI. */
final class CloudWatchLogs {
    private final Supplier<ProcessBuilder> cli;

    CloudWatchLogs(Supplier<ProcessBuilder> cli) {
        this.cli = cli;
    }

    record Target(String region, String group, String stream) {
        Target {
            if (region == null || region.startsWith("-") || region.endsWith("-") || !region.matches("[a-z0-9-]++"))
                throw new IllegalArgumentException("Enter the region, such as eu-west-1.");
            if (group == null || group.startsWith("-") || group.length() > 512 || !group.matches("[A-Za-z0-9._/#-]++"))
                throw new IllegalArgumentException("Check the log group name.");
            if (stream == null
                    || stream.isBlank()
                    || stream.startsWith("-")
                    || stream.length() > 512
                    || stream.chars().anyMatch(c -> c == ':' || c == '*' || Character.isISOControl(c)))
                throw new IllegalArgumentException("Check the log stream name.");
        }

        String label() {
            return region + " · " + group + " · " + stream;
        }
    }

    TextLogSource stream(Target target, Consumer<String> status) {
        var builder = cli.get();
        builder.command()
                .addAll(List.of(
                        "logs",
                        "tail",
                        target.group(),
                        "--region",
                        target.region(),
                        "--log-stream-names",
                        target.stream(),
                        "--since",
                        "5m",
                        "--follow",
                        "--format",
                        "detailed",
                        "--no-cli-pager",
                        "--color",
                        "off"));
        return TextLogSource.cloudWatch("AWS logs · " + target.label(), builder, status);
    }
}

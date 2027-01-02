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

/** Open the log of one completed GitHub Actions job with the GitHub CLI. */
final class GitHubJob {
    private final Supplier<ProcessBuilder> cli;

    GitHubJob(Supplier<ProcessBuilder> cli) {
        this.cli = cli;
    }

    record Job(String repository, String id) {
        Job {
            if (repository == null || !repository.matches("[A-Za-z0-9][A-Za-z0-9_.-]*+/[A-Za-z0-9][A-Za-z0-9_.-]*+"))
                throw new IllegalArgumentException("Enter the repository as owner/name.");
            if (id == null || !id.matches("[0-9]++"))
                throw new IllegalArgumentException("Enter the job ID as a number.");
        }

        String label() {
            return repository + " · " + id;
        }
    }

    TextLogSource stream(Job job, Consumer<String> status) {
        var builder = cli.get();
        builder.command().addAll(List.of("run", "view", "--job", job.id(), "--log", "--repo", job.repository()));
        return TextLogSource.githubJob("GitHub job · " + job.label(), builder, status);
    }
}

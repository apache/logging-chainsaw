#!/bin/sh
# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements.  See the NOTICE file distributed with
# this work for additional information regarding copyright ownership.
# The ASF licenses this file to you under the Apache License, Version 2.0
# (the "License"); you may not use this file except in compliance with
# the License.  You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

set -eu
cd "$(dirname "$0")"
classpath=target/chainsaw-runtime.txt
if [ ! -s "$classpath" ] || [ ! -f target/classes/org/apache/log4j/chainsaw/ChainsawStarter.class ] ||
   [ -n "$(find src/main pom.xml -type f -newer "$classpath" -print -quit)" ]; then
    echo "Building Chainsaw with Maven. Use JDK 21."
    (
        # Packaging adds a descriptor that breaks classpath compilation.
        descriptor=target/classes/module-info.class
        if [ -f "$descriptor" ]; then
            backup=$(mktemp target/module-info.XXXXXX)
            mv "$descriptor" "$backup"
            trap 'mv "$backup" "$descriptor"' EXIT
        fi
        mvn -q -Dflatten.skip=true compile dependency:build-classpath \
            -DincludeScope=runtime -Dmdep.regenerateFile=true -Dmdep.outputFile="$classpath"
    )
    test -s "$classpath"
    touch "$classpath"
fi
exec "${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "target/classes:$(cat "$classpath")" org.apache.log4j.chainsaw.ChainsawStarter "$@"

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
# Run from the project root after a clean packaging build.
fail() {
    echo "$*" >&2
    exit 1
}

mode=${1:-check}
set -- target/apache-chainsaw-*-src.zip
[ "$#" -eq 1 ] && [ -f "$1" ] || fail "Expected one source ZIP in target."
name=$(basename "$1" -src.zip)
work=$(mktemp -d "${TMPDIR:-/tmp}/chainsaw-packaging.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
grep -Eq '^Copyright 2002-[0-9]{4} The Apache Software Foundation$' NOTICE ||
    fail "Check the Chainsaw copyright line."
grep -Fxq 'This product includes software developed at' NOTICE || fail "Check the ASF attribution."
for file in LICENSE NOTICE; do
    unzip -p "target/$name.jar" "META-INF/$file" | cmp "$file" - || fail "Check $file inside the application JAR."
done
unzip -p "target/$name.jar" META-INF/MANIFEST.MF | tr -d '\r' > "$work/manifest"
grep -Fxq "Implementation-Version: ${name#apache-chainsaw-}" "$work/manifest" ||
    fail "Check the application version in the JAR manifest."
if grep -Eq '^ChainsawRelease(Version|Manager|Key):' "$work/manifest"; then
    fail "Keep the website release metadata out of the application JAR."
fi
unzip -q "$1" -d "$work/source"
source_dir="$work/source/$name"
[ "$(ls -A "$work/source")" = "$name" ] || fail "Expected a single $name directory."
for file in pom.xml .mvn/jvm.config LICENSE NOTICE README.md HOWTOBUILD.txt start.sh spotbugs-exclude.xml \
    docs/examples/checkout.log docs/examples/payments.log docs/images/checkout.png docs/images/trace.png \
    src/main/java/org/apache/log4j/chainsaw/ChainsawStarter.java src/main/filtered/chainsaw-build.properties \
    src/main/resources/logo.icns src/test/packaging.sh src/test/resources/org/apache/log4j/chainsaw/source/logback.log; do
    cmp "$file" "$source_dir/$file" || fail "Check $file in the source ZIP."
done
[ -x "$source_dir/start.sh" ] || fail "The source launcher must be executable."
[ -z "$(find "$source_dir" \( -name .git -o -name target -o -name .flattened-pom.xml -o -name '*.jar' -o -name '*.class' \) -print)" ] ||
    fail "Remove generated files and build outputs from the source ZIP."

[ ! -d "$source_dir/src/site" ] || fail "Keep the historical website out of the source ZIP."
if find "$source_dir/src/main" \( -path '*/chainsaw/icons/*.gif' -o -name Chainsawv2.gif \) | grep -q .; then
    fail "Remove legacy graphics from the source distribution."
fi
unzip -Z1 "target/$name.jar" > "$work/entries"
if grep -E '^org/apache/log4j/chainsaw/(icons/.*|doc-files/Chainsawv2)[.]gif$' "$work/entries"; then
    fail "Remove legacy graphics from the application JAR."
fi

check_binary_notice() {
    cmp src/assembly/NOTICE "$1/NOTICE" || fail "Check the binary NOTICE."
    head -n "$(wc -l < NOTICE | tr -d ' ')" "$1/NOTICE" | cmp NOTICE - || fail "Check the binary attribution."
    grep -Fq 'Tim Fennell' "$1/NOTICE" || fail "Check the Log4j Core attribution."
    grep -Fq 'Christian Grobmeier' "$1/NOTICE" || fail "Check the JJSON attribution."
}

unzip -q "target/$name-bin.zip" "$name/NOTICE" "$name/LICENSE" -d "$work/bin"
check_binary_notice "$work/bin/$name"
cmp LICENSE "$work/bin/$name/LICENSE"

check_portable() {
    root="$1/$name"
    [ "$(ls -A "$1")" = "$name" ] || fail "Expected a single $name directory."
    check_binary_notice "$root"
    for file in LICENSE HOWTOBUILD.txt; do
        cmp "$file" "$root/$file" || fail "Check $file in $1."
    done
    [ -x "$root/bin/chainsaw" ] || fail "The portable launcher must be executable."
    sh -n "$root/bin/chainsaw"
    [ -s "$root/bin/chainsaw.bat" ] || fail "Missing Windows launcher."
    version=${name#apache-chainsaw-}
    cmp "target/$name.jar" "$root/repo/log4j/apache-chainsaw/$version/$name.jar"
    diff -r target/appassembler/repo "$root/repo"
}

unzip -q "target/$name-standalone.zip" -d "$work/portable"
check_portable "$work/portable"
mkdir "$work/tar"
tar -xzf "target/$name-standalone.tar.gz" -C "$work/tar"
check_portable "$work/tar"

if [ "$mode" = "--rebuild" ]; then
    # Compare only the portable outputs. Do not generate a second native installer.
    (cd "$source_dir" && mvn -B clean package '-Ppackaging,!mac' -DskipTests)
    for artifact in "$name.jar" "$name-src.zip" "$name-standalone.zip" "$name-standalone.tar.gz"; do
        cmp "target/$artifact" "$source_dir/target/$artifact" || fail "Rebuilt $artifact differs."
    done
fi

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

# Run from the project root after mvn clean package -Ppackaging -DskipTests.
$ErrorActionPreference = 'Stop'
$archives = @(Get-ChildItem target -Filter '*-standalone.zip')
if ($archives.Count -ne 1) { throw 'Expected one portable ZIP in target.' }
$archive = $archives[0]
Get-FileHash $archive.FullName -Algorithm SHA512 | Format-List
$root = Join-Path $env:TEMP ("Chainsaw test " + [guid]::NewGuid())
$profileDir = Join-Path $root 'user'
$agent = Join-Path $root 'probe.jar'
$manifest = Join-Path $root 'manifest.txt'
$log = Join-Path $profileDir 'probe.log'
$pidFile = Join-Path $profileDir 'java.pid'
$previousOptions = $env:JAVA_TOOL_OPTIONS
try {
    Expand-Archive -LiteralPath $archive.FullName -DestinationPath $root
    $app = Join-Path $root ($archive.BaseName -replace '-standalone$', '')
    $settings = New-Item -ItemType Directory -Force -Path "$profileDir\.chainsaw"
    Set-Content "$settings\chainsaw.global.properties" 'confirmExit=false' -Encoding ascii
    Set-Content $manifest 'Premain-Class: org.apache.log4j.chainsaw.PortableLauncherProbe' -Encoding ascii
    jar cfm $agent $manifest -C target/test-classes org/apache/log4j/chainsaw/PortableLauncherProbe.class
    if ($LASTEXITCODE -ne 0) { throw 'Cannot create the launcher test agent.' }

    # Exercise the shipped batch file, including its default asynchronous javaw launch.
    $env:JAVA_TOOL_OPTIONS = '"-javaagent:{0}" "-Duser.home={1}"' -f $agent, $profileDir
    & "$app\bin\chainsaw.bat"
    if ($LASTEXITCODE -ne 0) { throw 'The Windows batch launcher failed.' }

    $deadline = (Get-Date).AddSeconds(90)
    while (!(Test-Path $pidFile) -or !(Get-Content $pidFile -Raw)) {
        if ((Get-Date) -ge $deadline) { throw 'The launcher did not start the test JVM.' }
        Start-Sleep -Milliseconds 250
    }
    $process = Get-Process -Id ([int](Get-Content $pidFile -Raw)) -ErrorAction SilentlyContinue
    if ($process) {
        if (!$process.WaitForExit(90000)) { throw 'Chainsaw did not exit within 90 seconds.' }
        if ($null -ne $process.ExitCode -and $process.ExitCode -ne 0) { throw "Chainsaw exited with code $($process.ExitCode)." }
    }
    if (!(Select-String -Path $log -Pattern '^PASS shutdown$' -Quiet)) {
        throw 'Chainsaw exited before completing the desktop checks.'
    }
    Get-Content $log | Where-Object { $_ -like 'PASS *' }
    Write-Output 'PASS Windows JVM exited'
    Remove-Item -LiteralPath $root -Recurse -Force
} catch {
    if (Test-Path $log) { Get-Content $log -Tail 80 }
    throw
} finally {
    $env:JAVA_TOOL_OPTIONS = $previousOptions
}

<!--
 Licensed to the Apache Software Foundation (ASF) under one or more
 contributor license agreements.  See the NOTICE file distributed with
 this work for additional information regarding copyright ownership.
 The ASF licenses this file to You under the Apache License, Version 2.0
 (the "License"); you may not use this file except in compliance with
 the License.  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.
-->

# Apache Chainsaw

Apache Chainsaw is a desktop log viewer. Open a local file, follow a remote
log over SSH or read Docker or Kubernetes container output. Filter events and inspect Java
stack traces without leaving the viewer.

[Run from source](#run-from-source) · [Open a log](#open-a-log) · [Save an investigation](#save-and-reopen-an-investigation)

[Investigate a failure during a rollout](#investigate-a-failure-during-a-rollout) · Kubernetes replicas and a VM log

## Trace a failed order across two logs

1. Select **Open snapshot** and open [payments.log](docs/examples/payments.log).
2. Open a new tab and repeat the step with [checkout.log](docs/examples/checkout.log).
3. Select **Order 1042 failed**. The summary shows a payment error.

![Checkout reports a payment error for order 1042 among unrelated orders.](docs/images/checkout.png)

Click **Trace request**. Both services recorded `trace.id` as `cart-1042`.
Chainsaw shows the nine matching events in time order in a new tab.
The original tabs still show the other orders.

Select **Authorization timed out** and click **Stack trace**.
The payment service retried the request before checkout reported the failure.
The first stack frame points to `Gateway.java:84`.

![The request tab shows the retry, the timeout and the Java stack trace.](docs/images/trace.png)

With live sources, the tab also shows new events with the same key and value.
See [Trace a request across sources](#trace-a-request-across-sources) for supported keys.

## Run from source

Use JDK 21 and Maven. Run `mvn -version` in the repository root and check
that Maven reports Java 21.

On macOS or Linux, run this command from the repository root.

```sh
./start.sh
```

The first run uses Maven to compile Chainsaw and resolve its dependencies.
Later runs reuse the build unless a source, resource or the POM is newer.
Chainsaw opens with one **New Tab**.

For Windows instructions, a clean build or the optional launcher scripts,
see [HOWTOBUILD.txt](HOWTOBUILD.txt).

On macOS, set the environment variable `CHAINSAW_OPENGL=true` before starting
Chainsaw to request the Java2D OpenGL pipeline. The JVM must support OpenGL.
Unset the variable and restart Chainsaw to restore the JVM defaults.

## Select a theme

On macOS, open the application preferences from the application menu.
On other platforms, select **View → Show Application-wide Preferences…**.
Select **Visuals**, then **FlatLaf Light**, **FlatLaf Dark** or a system theme.
Click **OK** and restart Chainsaw. **Cancel** discards the pending theme change.

## Open a log

Select **+** or press **Ctrl+T** (**⌘T** on macOS) to open a new tab.
Choose a source to replace the picker in that tab. Press **Ctrl+W**
(**⌘W** on macOS) to close the selected tab and stop its reader.
Closing the last tab closes its window and stops all readers in that window.
Use **File → New Window** or **Ctrl+N** (**⌘N** on macOS) for an independent window.
Windows share bookmarks, SSH hosts and recent files. Each window reads its own copy of an open source.
On macOS, use **⌘N** or click the Dock icon to reopen Chainsaw after closing all windows.
Use **⌘Q** to quit. On Windows and Linux, closing the last window quits Chainsaw.
Use **Ctrl+Shift+N** (**⌘⇧N** on macOS) to find the next colorized event.
Use **Ctrl+Shift+T** (**⌘⇧T** on macOS) to toggle the logger sidebar.

Select **Open file** or drop files onto the tab to follow new lines.
Select **Open snapshot** to read a file once. Use **Open ▾** on the toolbar
to access files, Docker, Kubernetes, a GitHub Actions job and SSH from any tab.

To try Chainsaw without a running service, select **Open snapshot** and open
[`spring-boot.log`](src/test/resources/org/apache/log4j/chainsaw/source/spring-boot.log).
Select the error event to inspect its stack trace.

**Recently opened** remembers the last five local paths and their Follow
or Snapshot mode. Reopening uses automatic format detection. **Clear**
removes the history without deleting files or bookmarks.

## Save and reopen an investigation

Choose **File → Save investigation…** to save local file paths, remote
bookmark names, filters, highlights and layout settings. Chainsaw stores
search text in plain text under `~/.chainsaw/investigations`. It excludes
log events and temporary remote commands.

In a new tab, choose **Open investigation…**. Review the current bookmark
targets, select the sources you want and click **Open selected sources**.
The preview does not start a connection.

## Open bookmarks

Select **Bookmarks → Open bookmarks…** or press **Ctrl+Shift+B** (**⌘⇧B** on macOS).
Select **Add source** to save a local file, SSH journal, Docker container, Kubernetes pod or GitHub Actions job.
For a file, keep **Follow new lines** selected to read new entries as they arrive.

Search by name, host or path. Click a source to open it. Click its star to
show it under **Favourites** and in the **Bookmarks** menu. Use **… → Move to
folder…** to select a folder or type a new name. Removing a bookmark leaves
the log file intact.

## Investigate a failure during a rollout

A checkout request fails intermittently after a deployment. You can reproduce
it, but you don't know which replica handled it. Open one tab for the replicas
and send the request again. You can leave Filebeat and Logstash running as usual.

### Which pod handled the request?

In this example, the pods in the `shop` namespace have the label
`app=checkout`. Each pod runs an application container named `web`.
You need [kubectl and permission to read pod logs](#follow-kubernetes-logs).

1. Open a new tab and choose **Kubernetes**. Select the context, enter
   `shop` under **Namespace** and choose **List pods**.
2. Select one checkout pod and its `web` container. Leave the **Add to tab**
   list empty. Select **Follow replacements by label** and enter `app=checkout`.
3. Choose **Bookmark and open…**. Name the bookmark **Checkout replicas**.
   Reopen it after a deployment to follow the current replicas by label.
4. Reproduce the failure. Enter `LEVEL >= ERROR` in **Refine**. Read the
   **Pod** and **Container** columns on the error row.
5. If the pod is `checkout-2`, **replace** the level filter with
   `PROP.POD == 'checkout-2'` to see the events leading up to the error.
   Use the actual pod name. Select the error and open **Stack trace** to
   inspect the Java exception.

To compare a specific pair of pods instead, use
[Add to tab](#combine-kubernetes-logs-in-one-tab). Label discovery runs
every ten seconds and supports up to eight matching containers. A short-lived
pod can disappear between checks. Use your central logs to look for events
you missed.

### Did the payment service receive the request?

Suppose payments runs on a VM and Filebeat forwards its log to Logstash.
If you have [SSH access](#follow-a-linux-source-over-ssh) and permission to
read the file, open another tab in the same window. Choose **SSH**, enter
the host, select **Log file**, enter `/var/log/payments/application.log`
and choose **Follow**. Open both sources before you reproduce the failure.

If both applications log the same `trace.id`, select the checkout error
and choose [Trace request](#trace-a-request-across-sources). Look for a
payment retry or timeout before the checkout error. An absent payment
event alone cannot prove that the request never arrived. Chainsaw can only
match events it has read and retained.

### When to use Kibana

Use Kibana to search yesterday's failures across the fleet, to query fields
added during ingestion, or when you only have access to indexed logs.
Chainsaw reads the container output and the VM file directly. It can show
a stack trace as the failure happens, even if forwarding has stopped.
It cannot recover fields that exist only in the index.

## Follow a Linux source over SSH

Select **SSH** in a new tab or **File → Stream over SSH…**. Enter an SSH alias
or `user@host`. Select **Choose key…** if the host needs a specific identity.
SSH must recognise the host key and authenticate without a prompt.

Select **Save host…** and enter a name to reuse the address and optional key
path. You can do this before you connect or select a service. Chainsaw saves
the profile in `~/.chainsaw/ssh-hosts/`. It does not copy the private key.

Select a profile in **Saved hosts** to use it for any SSH source. To update
it, edit the address or key, select **Save host…** and confirm the same name.
**Forget…** removes the profile. Existing bookmarks keep their own connection
settings. Entries labelled **Bookmark** come from those bookmarks.

- **System services** and **User services** list running systemd services.
  Select **Connect**, search for a unit, select it and choose **Follow**.
  User services belong to the SSH account.
- **Log file** follows an absolute path, such as `/var/log/application.log`.
  Chainsaw uses `tail -F` to read the last 250 lines and follow replacements.
- **Docker containers** lists running containers after **Connect**. The remote
  account needs the Docker CLI and daemon access. No local Docker CLI is required.
- **System journal · current boot** and **Kernel messages** use the remote
  journal. Journal streams start with up to 100 entries and resume by cursor.
- **Custom command** runs the command you enter on the remote host. Use
  trusted commands only. Keep passwords out of the command.

## Read container output

Chainsaw recognises Compose prefixes such as `api-1 | ` in files and streams.
The **Service** column shows the prefix name. A change of service starts
a separate event. Chainsaw removes ANSI colours before parsing each line.
Select **Original** to see the input with its prefix and colour codes.

For logfmt, include a recognised `level` and a `msg` or `message` field.
For example, `time="2025-01-02T03:04:05Z" level=warn msg="scan paused" count=42`
shows **WARN** and **scan paused**. The context retains `count`.
Docker recording time supplies the date when the record has no timestamp.

## Follow Kubernetes logs

Install `kubectl` on the PATH used by Chainsaw. Use a trusted kubeconfig
and an account that can authenticate without an interactive prompt.

1. Select **Kubernetes** in a new tab or **File → Open Kubernetes logs…**.
2. Select a context. Chainsaw requests its namespaces without changing your
   current kubectl context. If namespace listing is restricted, type a known namespace.
3. Choose **List pods**, then select a pod and one application container.
4. Choose **Open logs** or **Bookmark and open…**.

Chainsaw requests the last 250 lines and follows new output. Your account
needs permission to list and get pods and to read pod logs in that namespace.
Stop or close the tab to disconnect. The container continues running.

A bookmark stores the context, namespace, pod and container names. It uses
the local kubectl configuration when reopened. If a rollout changes the
pod name, select the replacement pod and save a new bookmark.

### Combine Kubernetes logs in one tab

Select a pod and container. Choose **Add to tab** for each container you want
to follow. Check the list, then choose **Open logs** or **Bookmark and open…**.
A combined tab follows up to eight containers in one namespace. It sorts events
by their parsed timestamps and shows the pod and container on each row.
Use `PROP.POD == 'orders-2'` or `PROP.CONTAINER == 'web'` in Refine.
Each reader parses multiline messages independently.

To follow replacements, start with an empty list. Select a pod and container,
enable **Follow replacements by label**, and enter one label such as
`app=checkout`. Chainsaw checks for running pods with that label and container
name every ten seconds. The selected pod supplies the container name. Only
matching pods contribute events. A bookmark saves the label and container
instead of the current pod names. If more than eight containers match, use a
narrower label. Close the tab to stop discovery and all its readers.

## Open a GitHub Actions job

Install the [GitHub CLI](https://cli.github.com) on the PATH used by Chainsaw
and sign in with an account that can read the repository.

1. Select **GitHub** in a new tab or **File → Open GitHub Actions job…**.
2. Enter the repository as `owner/name` and the numeric job ID.
3. Choose **Open job** or **Bookmark and open…**.

Chainsaw reads the log of the completed job once with
`gh run view --job <id> --log --repo <owner/name>`. The tab is a snapshot. It
does not follow the job and does not reconnect. Each event has a **JOB** and a
**STEP** property for filtering, and its time is the time GitHub recorded for
the line. A stack trace stays with its exception inside one step. A line
without the GitHub prefix is shown unchanged.

If the read fails, the tab stops and the status bar shows the `gh` exit status.
Check that the job has finished, the repository, the job ID and your access.

A bookmark stores the repository and the job ID. It uses the local `gh`
sign-in when reopened.

## Open Docker logs

Make sure Chainsaw can find the Docker CLI on its PATH. Select **File →
Open Docker logs…**. Chainsaw lists containers in the current local context.
For a remote host, select **Add SSH host…**. Enter a new Docker context
name and an SSH alias or `user@host`. Select **Save context** to store it
in the Docker CLI without changing the default context. Select **Connect**
to list the remote containers. The SSH account needs Docker access. Search by container, project,
service or image. Select **Open logs** to follow the last 250 lines without
saving a bookmark.

If discovery fails for a simple SSH context, select **Retry with a fresh connection**.
Chainsaw opens a separate SSH connection and runs the Docker CLI on that host.
It uses this route for the selected stream. Existing SSH sessions and the
default Docker context stay unchanged. For custom ports, use an SSH alias.
The retry does not change saved bookmarks or grant Docker permissions.

**Waiting for output** means the reader is active and has received no events.
**No output** means the command finished without events. If **Docker failed**
appears, check the status bar for the error.

Chainsaw lists logger names that it finds in the application output. Lines
without a logger stay in the table. If you see **No logger detected**, select
**Preview layout…** in the source bar. Paste a pattern and sample lines, then
select **Preview**. Select **Apply to new lines** to change the current stream.
Existing rows stay unchanged. To reuse a layout, save it in a bookmark.

Select **Bookmark and open…** to save the source. Set the initial tail
(1 to 10,000 lines), Follow and an optional Java layout. You can also reach
the picker from **Bookmarks → Docker → Add container…**.

Reopening the bookmark looks up the container by name in the saved context.
For Compose, you can track the project and service instead. Select a replica
if several match. Chainsaw combines standard output and standard error for
parsing. **Stop Reading** stops the log reader and leaves the container running.

When **Follow** loses the Docker stream at the end of the log, Chainsaw
retries the same container ID. The delay increases from 1 to 60 seconds.
Select **File → Reconnect** to retry immediately or resume a stopped reader.
Chainsaw uses Docker timestamps to skip lines already read in this tab.
It removes the timestamp prefix before parsing the application log.

If Docker reports an error, check the container and permissions before
reconnecting. If the container was replaced, reopen its bookmark to find
the new ID. A new tab starts with the configured initial tail.

## Preview a Java layout

Select **File → Open with Java Layout…**. Select **Import configuration…**
to read a local Log4j 2 XML or UTF-8 properties file, `logback.xml` or
`logback-spring.xml`. The file size limit is 1 MiB. Choose a Console,
File or RollingFile appender. Chainsaw reads the layout without starting
appenders or opening their destinations. It resolves literal properties
from the same file only. It rejects DTDs and ignores includes.

For Logback, select the appender and profile that produced your sample.
Chainsaw lists Spring profile alternatives without evaluating them. It supports
the default pattern encoder and PatternLayoutEncoder. It skips external
property sources, Spring lookups and custom converter registrations.

For PatternLayout or a Logback encoder, check the imported pattern. For JsonLayout or
JsonTemplateLayout, paste one JSON object per line. The source uses
automatic detection for supported JSON fields. Chainsaw does not load
custom templates or parse complete JSON arrays.

To enter a pattern manually, choose Log4j 2 or Logback.
Paste the pattern and a few raw log lines. Select **Preview** to compare
each line with its parsed fields. For example, try this pattern.

```text
%d{HH:mm:ss.SSS} [%thread] %-5level %logger | %X{request} - %msg%n
```

```text
12:34:56.789 [main] INFO  orders.Store | abc - saved
```

The pattern must include a time, level, logger and final message. Separate
fields with literals. Use `HH:mm:ss`, optionally with milliseconds and a
`yyyy-MM-dd` prefix. Times use the local zone. Use `%%` for a literal percent sign. Abbreviated logger
names and unsupported converters cause a preview error.

For clock-only Java logs, automatic detection and pasted patterns start with
today in the local time zone. A change from 23:xx to 00:xx advances the
inferred date by one day. During that first hour, late 23:xx lines keep the
previous date. A clock alone cannot establish the date of an archived log.
Docker recording timestamps take precedence over a clock without a date.

Once a header matches, choose **Open File…**, **Follow File…** or
**Stream over SSH…**. Only this source uses the pattern. If automatic detection
misses a header, choose **Preview layout…** on a followed file, plain SSH
stream or Docker tab. Paste a pattern and sample lines, then preview and
apply the layout to new lines. To reset a live source, select its tab and choose **File → Use Automatic Detection for New
Lines**. Previous rows keep their original interpretation.

## Read java.util.logging text

Automatic detection recognises the default two-line JDK SimpleFormatter
output tested with US English and German messages. Chainsaw interprets
timestamps in the local time zone and keeps the original level in the
message and the `JUL_LEVEL` property. For example, filter with
`PROP.JUL_LEVEL == 'SEVERE'`.

Chainsaw groups the header, level line and Java exception. When the source
includes a class and method, Chainsaw stores them as location information.
Unrecognised headers and levels remain readable as text.

## Read JSON Lines

Open a UTF-8 file or follow an SSH command that emits one JSON object per line.
Chainsaw recognises Log4j records with `instant` or `timeMillis`, `level`,
`loggerName` and a string `message`. It reads string entries from `contextMap`.

For ECS, supply `@timestamp`, `log.level`, `log.logger` and `message`.
Chainsaw reads dotted and nested fields, including the service name, thread,
trace identifiers and error stack trace. If a record cannot be mapped, the
message column shows the original line. The same applies if a mapped key appears twice.
Select **Original** to see all fields of a parsed event. Chainsaw keeps the
original UTF-8 bytes within the history limit. A Log4j `thrown` string or
an exception object with `extendedStackTrace` and `cause` appears with the message.

For other field names, select **File → Open with Java Layout… → JSON paths**.
Enter a mapping and paste a sample. For example, use the following mapping
for a nested timestamp and a message in `body.text`.

```text
time=meta.at level=severity logger=category message=body.text
```

Select **Preview**. Map all four fields. Use an ISO timestamp with an offset
or integer epoch milliseconds. You can also map `thread`, `context` (a map of
strings) and `exception`. Dots separate object keys. Use one object per line.
Chainsaw does not expand arrays or load external templates.

## Inspect diagnostic context

Select an event and open **Context…** in the details toolbar. The inspector
lists the mapped fields, their origins, Thread Context stack entries and NDC.
Log4j JSON uses `contextMap`, `contextStack` and `ndc`. Logback patterns use
`%mdc{key}` or `%X{key}`. An empty pattern field cannot tell you whether
the application supplied an empty string or omitted the value.

- Select **Show column** to display the field in the current tab. The column
  distinguishes `(absent)` from `(empty)`. Stack positions start at zero.
- Select **Match across sources** to open a live tab with matching history
  and new events. Matching compares the field and value exactly, including
  case, punctuation and leading zeros. An absent key never matches an empty
  string. The tab includes the selected column.

XML and ZIP snapshots preserve MDC entries, the map origin, stack entries
and NDC. They contain the parsed message, not the original JSON, unmapped
JSON fields, column selections or live filters. Snapshots can contain
sensitive context values.

## Trace a request across sources

Select an event and click **Trace request** in the details toolbar. The button
uses the first nonblank key in this order — `trace.id`, `traceId`, `trace_id`,
`request.id`, `requestId`, `request_id`, `X-Request-ID`. The tooltip shows the key.
For another key, use **Context… → Match across sources**. The tab matches
the same key and exact value in retained events and incoming batches.

The request tab starts in chronological order. Late events take their place
by timestamp. Ties use service, source label and arrival order within the
source. A `~` marks a date or time zone supplied by Chainsaw. **No time**
means the source supplied no timestamp. These rows appear last in ascending
order. XML and ZIP snapshots preserve these markers. Chainsaw does not
correct differences between host clocks.

Select **Clear request** to reload available history from all sources and
continue with all incoming events. History limits and any separate Refine
filter still apply. The original source tabs keep their own filters.

## Identify the source of an event

Expression tabs show a **SOURCE** column. Use the displayed value in a filter,
for example `PROP.SOURCE == 'app.log #123456789abc'`. Each text file or SSH
session gets a new suffix when you open it. Rotation and reconnects within
that session keep the same suffix. Stopping a stream keeps the labels on
the events you have already received.

XML and ZIP snapshots retain these labels. Generated labels include the file
name or SSH host, so check them before sharing a snapshot.

## Browse a large log

Select **File → Browse Large Log…** for a static UTF-8 text file. Use First,
Previous, Next or Last. To jump to a page, enter its number and press Return.

Chainsaw reads about 64 KiB at a time in a separate read-only window.
It looks back up to 4 KiB for a line break. A long line or a stack trace
can span pages. Reopen the file if Chainsaw detects a change.

Use **Open Snapshot…** for parsed events, Find and Refine. Use **Open and Follow…**
for a growing log.

## Cyclic history

Each cyclic history retains the newest events within the row limit and an estimated
128 MiB event budget. To change the budget, set the JVM property
`-Dchainsaw.maxRetainedBytes=67108864` for 64 MiB. Use a positive number of bytes.

The estimate includes 256 bytes per event, two bytes per UTF-16 code unit in
event text and metadata, and 64 bytes per property or MDC entry at admission.
If one event exceeds the budget, Chainsaw skips it and shows the count above the table.
Clear the history to reset the count. Disabling cyclic mode removes both limits.

The budget excludes later edits, search results, incoming queues and other UI storage.
Allow additional heap for these and for other open tabs.

## Issue tracking

We have been using Jira in the past:
https://issues.apache.org/jira/browse/CHAINSAW

The current issue tracker is hosted by GitHub:
https://github.com/apache/logging-chainsaw/issues

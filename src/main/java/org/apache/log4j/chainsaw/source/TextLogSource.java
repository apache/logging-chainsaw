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
package org.apache.log4j.chainsaw.source;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.SwingUtilities;
import org.apache.log4j.chainsaw.ChainsawEventBatchListener;
import org.apache.log4j.chainsaw.logevents.ChainsawLoggingEvent;
import org.apache.log4j.xml.XMLDecoder;

/** A single tab with a local text file or the standard output of an SSH command. */
public final class TextLogSource {
    private String name;
    private final String transport;
    private final List<ChainsawEventBatchListener> listeners = new ArrayList<>();

    private final String source;
    private final Path file;
    private final boolean follow;
    private final boolean xmlSnapshot;
    private final ProcessBuilder command;
    private final Consumer<String> status;
    private final Function<String, ProcessBuilder> journalCommand;
    private volatile JavaLayout layout;
    private String bookmarkName;

    private volatile String cursor;
    private Function<String, ProcessBuilder> dockerCommand;
    private volatile DockerPosition dockerPosition;

    // Docker --since includes the boundary timestamp. Several physical lines can share it.
    private record DockerPosition(String time, long count) {}

    private static final java.util.regex.Pattern DOCKER_TIME =
            java.util.regex.Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}[.][0-9]{9}Z");

    private volatile String lastReceipt = "";
    private volatile Thread worker;
    private volatile boolean started;
    private Process process;
    private static final int WITHOUT_LOGGER = 1;
    private static final int WITH_LOGGER = 2;
    private volatile int dockerOutput;
    private volatile String streamStatus = "";

    public TextLogSource(Path file, boolean follow, Consumer<String> status) {
        transport = "File";
        this.file = file;
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        this.xmlSnapshot = name.endsWith(".xml") || name.endsWith(".zip");
        this.follow = follow && !xmlSnapshot;
        this.command = null;
        this.journalCommand = null;
        this.status = status;
        setName(file.getFileName().toString());
        source = sessionLabel(getName());
    }

    public void removeChainsawEventBatchListener(ChainsawEventBatchListener listener) {
        listeners.remove(listener);
    }

    public void addChainsawEventBatchListener(ChainsawEventBatchListener listener) {
        listeners.add(listener);
    }

    public JavaLayout layout() {
        return layout;
    }

    public Path file() {
        return file;
    }

    public String bookmarkName() {
        return bookmarkName;
    }

    public void setBookmarkName(String name) {
        bookmarkName = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public static TextLogSource ssh(String host, String command, Consumer<String> status) {
        return ssh(host, command, null, status);
    }

    public static TextLogSource ssh(String host, String command, Path identity, Consumer<String> status) {
        return new TextLogSource("SSH " + host, sshCommand(host, command, identity), status);
    }

    public static TextLogSource journal(String host, String command, Path identity, Consumer<String> status) {
        return new TextLogSource(
                "SSH " + host,
                sshCommand(host, command, identity),
                status,
                remote -> sshCommand(host, remote, identity));
    }

    private static String sessionLabel(String name) {
        return name.replaceAll("[^a-zA-Z0-9._ -]", "_") + " #"
                + UUID.randomUUID().toString().substring(24);
    }

    static ProcessBuilder sshCommand(String host, String command) {
        return sshCommand(host, command, null);
    }

    public static void validateSshHost(String host) {
        String[] parts = host.split("@", -1);
        if (parts.length > 2 || host.length() > 255) {
            throw new IllegalArgumentException("Enter an SSH alias, a host name or user@host.");
        }
        for (String part : parts) {
            if (!part.matches("[a-zA-Z0-9_][a-zA-Z0-9_.-]*")) {
                throw new IllegalArgumentException("Enter an SSH alias, a host name or user@host.");
            }
        }
    }

    public static ProcessBuilder sshCommand(String host, String command, Path identity) {
        validateSshHost(host);
        if (command.isBlank() || command.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Enter a remote command.");
        }

        // Only SSH interprets the destination. The remote shell runs the command the user confirmed.
        ProcessBuilder ssh = new ProcessBuilder(
                "ssh",
                "-nT",
                "-o",
                "BatchMode=yes",
                "-o",
                "ConnectTimeout=15",
                "-o",
                "StrictHostKeyChecking=yes",
                "-o",
                "ClearAllForwardings=yes",
                "-o",
                "ServerAliveInterval=30",
                "-o",
                "ServerAliveCountMax=3");
        if (identity != null) {
            ssh.command()
                    .addAll(List.of(
                            "-o",
                            "IdentitiesOnly=yes",
                            "-i",
                            identity.toAbsolutePath().toString()));
        }
        ssh.command().add("--");
        ssh.command().add(host);
        ssh.command().add(command);
        return ssh;
    }

    TextLogSource(String name, ProcessBuilder command, Consumer<String> status) {
        this(name, command, status, null);
    }

    TextLogSource(
            String name,
            ProcessBuilder command,
            Consumer<String> status,
            Function<String, ProcessBuilder> journalCommand) {
        this(name, command, status, journalCommand, "SSH");
    }

    public static TextLogSource remote(
            String label,
            String command,
            Function<String, ProcessBuilder> connection,
            boolean journal,
            Consumer<String> status) {
        return new TextLogSource(label, connection.apply(command), status, journal ? connection : null);
    }

    public static TextLogSource docker(String name, ProcessBuilder builder, Consumer<String> status) {
        return new TextLogSource(name, builder.redirectErrorStream(true), status, null, "Docker");
    }

    public static TextLogSource dockerFollow(
            String name, Function<String, ProcessBuilder> command, Consumer<String> status) {
        var source = docker(name, command.apply(null), status);
        source.dockerCommand = command;
        return source;
    }

    public static TextLogSource kubernetes(String name, ProcessBuilder command, Consumer<String> status) {
        return new TextLogSource(name, command, status, null, "Kubernetes");
    }

    public interface KubernetesStreams {
        void follow(ChainsawEventBatchListener listener, Consumer<String> state)
                throws IOException, InterruptedException;
    }

    private KubernetesStreams streams;
    private List<String> selection;

    public static TextLogSource combinedKubernetes(
            String name, List<String> identity, KubernetesStreams streams, Consumer<String> status) {
        var source = kubernetes(name, null, status);
        source.streams = streams;
        source.selection = List.copyOf(identity);
        return source;
    }

    public boolean isCombinedKubernetes() {
        return streams != null;
    }

    public boolean isKubernetes() {
        return "Kubernetes".equals(transport);
    }

    /** Read the log of one completed GitHub Actions job. The command ends when the log is read. */
    public static TextLogSource githubJob(String name, ProcessBuilder command, Consumer<String> status) {
        return new TextLogSource(name, command, status, null, "GitHub");
    }

    public boolean isGitHub() {
        return "GitHub".equals(transport);
    }

    private TextLogSource(
            String name,
            ProcessBuilder command,
            Consumer<String> status,
            Function<String, ProcessBuilder> journalCommand,
            String transport) {
        this.transport = transport;
        this.journalCommand = journalCommand;
        this.file = null;
        this.xmlSnapshot = false;
        this.follow = false;
        this.command = command;
        this.status = status;
        setName(name);
        int separator = isKubernetes() || isGitHub() ? -1 : name.lastIndexOf('@');
        source = sessionLabel(separator < 0 ? name : "SSH " + name.substring(separator + 1));
    }

    /** The input mode and location, independent of the current connection state. */
    public String getSourceDescription() {
        if (file == null) return getSourceLabel();
        return (follow ? "Follow · " : "File · ") + getSourceLabel();
    }

    public String getSourceLabel() {
        if (file != null) {
            return file.toAbsolutePath().toString();
        }
        if (isDocker() || isKubernetes() || isGitHub()) return getName();
        // Never display the complete command. It can contain credentials.
        List<String> args = command.command();
        String remote = args.get(args.size() - 1).trim();
        String[] tokens = remote.split(" +");
        int start = 0;
        if ("sudo".equals(tokens[0])) {
            start = tokens.length > 1 && "-n".equals(tokens[1]) ? 2 : 1;
        }
        if (start >= tokens.length || !"journalctl".equals(tokens[start])) {
            return getName();
        }
        List<String> units = new ArrayList<>();
        for (int i = start + 2; i < tokens.length; i++) {
            if (("-u".equals(tokens[i - 1]) || "--unit".equals(tokens[i - 1]))
                    && tokens[i].matches("[a-zA-Z0-9_@.-]+")) {
                units.add(tokens[i]);
            }
        }
        return getName() + " · systemd journal" + (units.isEmpty() ? "" : " · " + String.join(", ", units));
    }

    /** Compare source details privately. Display names can collide or change. */
    public boolean matchesOpenSource(TextLogSource requested, boolean fromPicker) {
        if (!transport.equals(requested.transport)
                || (!fromPicker && !"SSH".equals(transport) && !isKubernetes() && !isGitHub())) return false;
        if (layout != requested.layout
                && (layout == null
                        || requested.layout == null
                        || layout.dialect() != requested.layout.dialect()
                        || !layout.pattern().equals(requested.layout.pattern()))) return false;
        if (file != null) {
            return follow == requested.follow
                    && (!follow || isRunning() || !started)
                    && file.toAbsolutePath()
                            .normalize()
                            .equals(requested.file.toAbsolutePath().normalize());
        }
        if (streams != null || requested.streams != null)
            return (isRunning() || !started) && java.util.Objects.equals(selection, requested.selection);
        return (isRunning() || streamStatus.isEmpty())
                && isJournal() == requested.isJournal()
                && command.command().equals(requested.command.command());
    }

    public boolean isDocker() {
        return "Docker".equals(transport);
    }

    public String getStreamStatus() {
        String state = streamStatus;
        if (isDocker() && (state.equals("Docker running") || state.equals("Docker ended"))) {
            return state + " · "
                    + switch (dockerOutput) {
                        case WITHOUT_LOGGER -> "No logger detected";
                        case WITH_LOGGER -> "Logger detected";
                        case WITH_LOGGER | WITHOUT_LOGGER -> "Some lines without a logger";
                        default -> state.equals("Docker running") ? "Waiting for output" : "No output";
                    };
        }
        return state + lastReceipt;
    }

    public boolean isRunning() {
        return worker != null;
    }

    /** A null layout restores automatic detection for subsequent lines. */
    public void setLayout(JavaLayout layout) {
        if (layout != null && (xmlSnapshot || isJournal())) {
            throw new IllegalArgumentException("Select a text file or a plain SSH command.");
        }
        this.layout = layout;
    }

    public boolean isSnapshotArchive() {
        return xmlSnapshot;
    }

    public boolean isLive() {
        return follow || (command != null && !isGitHub()) || streams != null;
    }

    public synchronized void start() {
        if (worker != null) {
            return;
        }
        if (command != null || streams != null) {
            if (dockerPosition == null) dockerOutput = 0;
            streamStatus = isJournal() ? "SSH connecting" : transport + " running";
        }
        started = true;
        worker = new Thread(this::read, "Chainsaw text reader");
        worker.setDaemon(true);
        worker.start();
    }

    public synchronized void shutdown() {
        if (worker != null) {
            worker.interrupt();
            worker = null;
            if (process != null) {
                process.toHandle().destroyForcibly();
                process = null;
            }
            if (command != null || streams != null) {
                streamStatus = transport + " stopped";
            }
            status.accept("Stopped " + getName());
        }
    }

    private void read() {
        boolean completed = false;
        String result = "Reading failed for " + getName();
        try {
            if (streams != null) {
                Thread owner = Thread.currentThread();
                streams.follow(
                        batch -> {
                            if (worker == owner) {
                                for (var listener : listeners) listener.receiveChainsawEventBatch(batch);
                            }
                        },
                        this::readerStatus);
                completed = true;
                result = "Finished reading " + getName();
                return;
            }
            Lines lines = new Lines();
            if (xmlSnapshot) {
                for (ChainsawLoggingEvent event :
                        new XMLDecoder().decode(file.toUri().toURL())) {
                    lines.events.add(event);
                    if (lines.events.size() >= 256) {
                        lines.flush();
                    }
                }
                lines.flush();
            } else if (file != null) {
                LogFileReader reader = new LogFileReader(file);
                do {
                    lines.receivedLine = false;
                    reader.readAvailable(lines);
                    if (follow) {
                        if (!lines.receivedLine) {
                            lines.finishEvent();
                        }
                        Thread.sleep(500);
                    }
                } while (follow);
                lines.finish();
            } else if (dockerCommand != null) {
                followDocker();
            } else if (isJournal()) {
                followJournal();
            } else {
                int exit = readCommand(lines, command);
                if (exit != 0) {
                    if ("Docker".equals(transport)) {
                        throw new IOException(
                                "Docker logs exited with status " + exit + ". Check the container and Docker access.");
                    }
                    if (isGitHub())
                        throw new IOException("gh run view exited with status " + exit
                                + ". Check that the job has finished, the repository, the job ID and your access.");
                    if (isKubernetes())
                        throw new IOException("kubectl logs exited with status " + exit
                                + ". Check pod availability and permission to read logs.");
                    throw new IOException("SSH exited with status " + exit + ". Check the host, key and command.");
                }
            }
            completed = true;
            result = "Finished reading " + getName();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException e) {
            result = "Cannot read " + getName() + ". " + e.getMessage();
        } finally {
            synchronized (this) {
                if (worker == Thread.currentThread()) {
                    worker = null;
                    process = null;
                    if (command != null || streams != null) {
                        streamStatus = transport + (completed ? " ended" : " failed");
                    }
                    status.accept(isDocker() && completed ? getStreamStatus() : result);
                }
            }
        }
    }

    public boolean isJournal() {
        return journalCommand != null;
    }

    public boolean canReconnect() {
        return isJournal() || dockerCommand != null;
    }

    public synchronized void reconnect() {
        if (canReconnect()) {
            shutdown();
            start();
        }
    }

    static int retrySeconds(int attempt) {
        return Math.min(60, 1 << Math.min(6, attempt - 1));
    }

    private static final java.util.regex.Pattern CURSOR = java.util.regex.Pattern.compile("[a-zA-Z0-9_=;:.-]{1,2048}");

    static String resumeCommand(String original, String cursor) {
        if (!CURSOR.matcher(cursor).matches() || !original.contains(" -n 100 ")) {
            throw new IllegalArgumentException("Invalid journal cursor or command.");
        }
        return original.replace(" -n 100 ", " --no-tail --after-cursor='" + cursor + "' ");
    }

    private synchronized void readerStatus(String state) {
        if (worker == Thread.currentThread()) {
            streamStatus = state;
            status.accept(getStreamStatus());
        }
    }

    private void followDocker() throws InterruptedException, IOException {
        int attempt = 0;
        while (worker == Thread.currentThread()) {
            var before = dockerPosition;
            var next = before == null ? command : dockerCommand.apply(before.time());
            readerStatus("Docker running");
            int exit = readCommand(new Lines(), next.redirectErrorStream(true));
            if (exit != 0 && exit != 255) {
                throw new IOException(
                        "Docker logs exited with status " + exit + ". Check the container and Docker access.");
            }
            if (!java.util.Objects.equals(before, dockerPosition)) attempt = 0;
            int seconds = retrySeconds(++attempt);
            readerStatus("Docker disconnected · retry " + attempt + " in " + seconds + "s");
            Thread.sleep(seconds * 1000L);
        }
    }

    private void followJournal() throws InterruptedException, IOException {
        int attempt = 0;
        while (worker == Thread.currentThread()) {
            String before = cursor;
            List<String> args = command.command();
            String original = args.get(args.size() - 1);
            ProcessBuilder next = journalCommand.apply(before == null ? original : resumeCommand(original, before));
            readerStatus(attempt == 0 ? "SSH connecting" : "SSH connecting · retry " + attempt);
            int exit;
            try {
                exit = readCommand(new Lines(), next);
            } catch (IOException ex) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                exit = 255;
            }
            if (exit != 0 && exit != 255) {
                throw new IOException("Journal command exited with status " + exit + ".");
            }
            if (!java.util.Objects.equals(before, cursor)) {
                attempt = 0;
            }
            int seconds = retrySeconds(++attempt);
            readerStatus("SSH disconnected · retry " + attempt + " in " + seconds + "s");
            Thread.sleep(seconds * 1000L);
        }
    }

    private int readCommand(Lines lines, ProcessBuilder builder) throws IOException, InterruptedException {
        if (worker != Thread.currentThread()) {
            throw new InterruptedException();
        }
        builder.redirectError(
                isKubernetes() || isGitHub() ? ProcessBuilder.Redirect.DISCARD : ProcessBuilder.Redirect.INHERIT);
        Process child;
        try {
            child = builder.start();
        } catch (IOException missing) {
            if (isGitHub()) throw new IOException("Cannot start gh. Check that the GitHub CLI is on PATH.", missing);
            throw missing;
        }
        try {
            synchronized (this) {
                if (worker != Thread.currentThread()) {
                    throw new InterruptedException();
                }
                process = child;
            }
            child.getOutputStream().close();
            try (InputStream stream = child.getInputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    lines.accept(buffer, count);
                    // A blocking read cannot flush the last event while a live command is idle.
                    long deadline = System.nanoTime() + 500_000_000L;
                    while (lines.parser.hasPending() && child.isAlive() && stream.available() == 0) {
                        if (System.nanoTime() - deadline >= 0) {
                            lines.finishEvent();
                            break;
                        }
                        Thread.sleep(25);
                    }
                }
            }
            if (dockerCommand != null) {
                int exit = child.waitFor();
                // SSH can disconnect in the middle of a timestamp or message. Replay that line in full.
                if (exit == 255) lines.discardPartialLine();
                else lines.finish();
                return exit;
            }
            if (!isJournal()) {
                lines.finish();
            }
            return child.waitFor();
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
            }
        }
    }

    /** Keep incomplete bytes until a newline, even if a UTF-8 character spans reads. */
    final class Lines {
        private final ByteArrayOutputStream partial = new ByteArrayOutputStream();
        private final List<ChainsawLoggingEvent> events = new ArrayList<>();
        private int observed = dockerOutput;
        private JavaLayout activeLayout = layout;
        private final TextLogParser parser = new TextLogParser("", activeLayout);
        private boolean receivedLine;
        private String batchCursor;
        private final DockerPosition boundary = dockerPosition;
        private DockerPosition seen = boundary;
        private DockerPosition delivered = seen;
        private long replay = boundary == null ? 0 : boundary.count();

        private boolean skipReplay(String time) {
            // Compare only with the previous connection. Stdout and stderr may interleave.
            if (boundary != null) {
                int order = time.compareTo(boundary.time());
                if (order < 0) return true;
                if (order == 0 && replay > 0) {
                    replay--;
                    return true;
                }
            }
            if (seen == null || time.compareTo(seen.time()) > 0) seen = new DockerPosition(time, 1);
            else if (time.equals(seen.time())) seen = new DockerPosition(time, seen.count() + 1);
            return false;
        }

        private final Thread owner = Thread.currentThread();
        private String job;
        private String step;

        private int find(byte[] bytes, int value, int start, int end) {
            for (int i = Math.max(start, 0); i < end; i++) {
                if (bytes[i] == value) return i;
            }
            return -1;
        }

        private void tagStep() {
            if (job == null) return;
            for (ChainsawLoggingEvent event : events) {
                if (event.getProperty("JOB") == null) {
                    event.setProperty("JOB", job);
                    event.setProperty("STEP", step);
                }
            }
        }

        /** Remove the job, step and time that gh writes before the log text. Other lines stay whole. */
        private int decodeStep(byte[] bytes, int start, int end) {
            int first = find(bytes, '\t', start, end);
            int second = first < 0 ? -1 : find(bytes, '\t', first + 1, end);
            if (second < 0) return start;
            int space = find(bytes, ' ', second + 1, end);
            int stop = space < 0 ? end : space;
            try {
                stepTime = java.time.Instant.parse(
                        new String(bytes, second + 1, stop - second - 1, java.nio.charset.StandardCharsets.US_ASCII));
            } catch (java.time.format.DateTimeParseException unrecognised) {
                return start;
            }
            String nextJob = new String(bytes, start, first - start, java.nio.charset.StandardCharsets.UTF_8);
            String nextStep = new String(bytes, first + 1, second - first - 1, java.nio.charset.StandardCharsets.UTF_8);
            if (!nextJob.equals(job) || !nextStep.equals(step)) {
                parser.finish(events);
                tagStep();
                job = nextJob;
                step = nextStep;
            }
            return Math.min(stop + 1, end);
        }

        private java.time.Instant stepTime;

        void accept(byte[] bytes, int count) throws IOException, InterruptedException {
            if (owner.isInterrupted()) {
                throw new InterruptedException();
            }
            int start = 0;
            for (int i = 0; i < count; i++) {
                if (bytes[i] == '\n') {
                    checkLength(i - start);
                    if (partial.size() == 0) {
                        addLine(bytes, start, i);
                    } else {
                        partial.write(bytes, start, i - start);
                        completePartial();
                    }
                    start = i + 1;
                }
            }
            checkLength(count - start);
            partial.write(bytes, start, count - start);
            flush();
        }

        private void checkLength(int length) {
            if (partial.size() + length > 1024 * 1024 + (dockerCommand == null ? 0 : 31)) {
                throw new IllegalArgumentException("A log line exceeds 1 MiB.");
            }
        }

        void discardPartialLine() throws InterruptedException {
            partial.reset();
            finishEvent();
        }

        void finish() throws InterruptedException {
            if (partial.size() > 0) {
                completePartial();
            }
            finishEvent();
        }

        private void finishEvent() throws InterruptedException {
            parser.finish(events);
            delivered = seen;
            flush();
        }

        private void completePartial() throws InterruptedException {
            byte[] line = partial.toByteArray();
            partial.reset();
            addLine(line, 0, line.length);
        }

        private void addLine(byte[] bytes, int start, int end) throws InterruptedException {
            if (end > start && bytes[end - 1] == '\r') end--;
            var previous = seen;
            java.time.Instant recorded = null;
            if (dockerCommand != null) {
                if (end - start < 31 || bytes[start + 30] != ' ') {
                    throw new IllegalArgumentException("Expected timestamped Docker output.");
                }
                String time = new String(bytes, start, 30, java.nio.charset.StandardCharsets.US_ASCII);
                if (!DOCKER_TIME.matcher(time).matches())
                    throw new IllegalArgumentException("Invalid Docker timestamp.");
                if (skipReplay(time)) return;
                recorded = java.time.Instant.parse(time);
                start += 31;
            }
            if (isGitHub()) {
                stepTime = null;
                start = decodeStep(bytes, start, end);
                recorded = stepTime;
            }
            receivedLine = true;
            int before = events.size();
            JavaLayout selected = layout;
            if (selected != activeLayout) {
                parser.changeLayout(selected, events);
                activeLayout = selected;
            }
            parser.accept(bytes, start, end, events, recorded);
            // The new header can finish the previous event while its own body is still pending.
            if (dockerCommand != null && events.size() > before) {
                delivered = parser.hasPending() ? previous : seen;
            }
            if (isJournal()) {
                if (parser.journalCursor == null
                        || !CURSOR.matcher(parser.journalCursor).matches()) {
                    throw new IllegalArgumentException("Missing or invalid journal cursor.");
                }
                batchCursor = parser.journalCursor;
            }
            if (events.size() >= (file == null ? 256 : 2048)) {
                flush();
            }
        }

        private void flush() throws InterruptedException {
            if (events.isEmpty()) {
                return;
            }
            tagStep();
            for (ChainsawLoggingEvent event : events) {
                if (isDocker()) {
                    observed |= event.m_logger == null || event.m_logger.isBlank() ? WITHOUT_LOGGER : WITH_LOGGER;
                }
                if (event.getProperty("SOURCE") == null) {
                    event.setProperty("SOURCE", source);
                }
            }
            // Wait for this batch before reading more, so a fast producer cannot flood the event queue.
            List<ChainsawLoggingEvent> batch = List.copyOf(events);
            events.clear();
            try {
                SwingUtilities.invokeAndWait(() -> {
                    if (worker == owner) {
                        for (ChainsawEventBatchListener listener : listeners) listener.receiveChainsawEventBatch(batch);
                        if (dockerCommand != null && worker == owner) dockerPosition = delivered;
                        if (isDocker() && worker == owner && observed != dockerOutput) {
                            dockerOutput = observed;
                            status.accept(getStreamStatus());
                        }
                        if (isJournal() && worker == owner) {
                            cursor = batchCursor;
                            String receipt = " · last received "
                                    + java.time.LocalTime.now().withNano(0);
                            if (!receipt.equals(lastReceipt) || !"SSH running".equals(streamStatus)) {
                                lastReceipt = receipt;
                                streamStatus = "SSH running";
                                status.accept(getStreamStatus());
                            }
                        }
                    }
                });
            } catch (InvocationTargetException e) {
                throw new IllegalStateException(e.getCause());
            }
        }
    }
}

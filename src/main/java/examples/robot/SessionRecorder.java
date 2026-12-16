package examples.robot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Writes one session per launch to {@code <baseDir>/<yyyy-MM-dd_HHmmss>/session.jsonl}.
 *
 * Each line is one message:
 * <pre>{"t_ms": 1796000000000, "topic": "/scan", "msg": { ...LaserScan... }}</pre>
 * {@code t_ms} is the wall-clock time the message was received, used by
 * {@link ReplayRobotIO} to reproduce the original timing. The topic field
 * leaves room for /odom, /tf, etc. in the same file later.
 *
 * Writes happen on a dedicated background thread so neither the WebSocket
 * thread nor the Swing EDT ever blocks on disk.
 */
public final class SessionRecorder implements AutoCloseable {
    public static final String FILE_NAME = "session.jsonl";
    private static final DateTimeFormatter FOLDER_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss");

    private final ObjectMapper mapper = new ObjectMapper();
    private final ExecutorService writerThread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "session-recorder");
        t.setDaemon(true);
        return t;
    });
    private final Path folder;
    private final BufferedWriter writer;
    private final AtomicLong count = new AtomicLong();
    private volatile boolean closed;

    /** Creates a new timestamped session folder under {@code baseDir}. */
    public SessionRecorder(Path baseDir) throws IOException {
        Path candidate = baseDir.resolve(LocalDateTime.now().format(FOLDER_FORMAT));
        // Two launches within the same second get distinct folders.
        for (int n = 2; Files.exists(candidate); n++) {
            candidate = baseDir.resolve(LocalDateTime.now().format(FOLDER_FORMAT) + "_" + n);
        }
        this.folder = Files.createDirectories(candidate);
        this.writer = Files.newBufferedWriter(folder.resolve(FILE_NAME), StandardCharsets.UTF_8);
    }

    /** Folder holding this session's files. */
    public Path folder() {
        return folder;
    }

    /** Number of messages written so far. */
    public long count() {
        return count.get();
    }

    /** Queues a scan for writing under the topic "/scan". */
    public void recordScan(RobotIO.Scan scan) {
        record("/scan", System.currentTimeMillis(), scan.toJson());
    }

    /** Queues an arbitrary message. Safe to call from any thread. */
    public void record(String topic, long receivedMillis, JsonNode msg) {
        if (closed) return;
        ObjectNode line = mapper.createObjectNode();
        line.put("t_ms", receivedMillis);
        line.put("topic", topic);
        line.set("msg", msg);
        writerThread.execute(() -> {
            try {
                writer.write(mapper.writeValueAsString(line));
                writer.newLine();
                // Flush roughly once a second at typical lidar rates so a crash loses little.
                if (count.incrementAndGet() % 10 == 0) writer.flush();
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        });
    }

    /** Flushes pending writes and closes the file. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        writerThread.shutdown();
        try {
            if (!writerThread.awaitTermination(5, TimeUnit.SECONDS)) {
                System.err.println("Recorder did not finish writing within 5 s.");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        try {
            writer.close();
        } catch (IOException ex) {
            System.err.println("Could not close recording: " + ex.getMessage());
        }
    }
}

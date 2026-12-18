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
 * Records robot messages to {@code <baseDir>/<yyyy-MM-dd_HHmmss>/session.jsonl} for later replay
 * with
 * {@link ReplayRobotIO}.
 * <p>
 * Each line is one JSON object: {@code {"t_ms": <receive time>, "topic": "/scan", "msg": {...}}}.
 * Writing happens on a single daemon thread so callers on the sensor thread never block on disk.
 */
public final class SessionRecorder implements AutoCloseable {
    /**
     * Name of the recording file inside each session folder.
     */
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

    /**
     * Creates a new, uniquely named session folder and opens its recording file.
     *
     * @param baseDir parent folder, created if missing
     * @throws IOException if the folder or file cannot be created
     */
    public SessionRecorder(Path baseDir) throws IOException {
        Path candidate = baseDir.resolve(LocalDateTime.now().format(FOLDER_FORMAT));
        for (int n = 2; Files.exists(candidate); n++) {
            candidate = baseDir.resolve(LocalDateTime.now().format(FOLDER_FORMAT) + "_" + n);
        }
        this.folder = Files.createDirectories(candidate);
        this.writer = Files.newBufferedWriter(folder.resolve(FILE_NAME), StandardCharsets.UTF_8);
    }

    /**
     * @return the session folder of this recording
     */
    public Path folder() {
        return folder;
    }

    /**
     * @return number of messages written so far
     */
    public long count() {
        return count.get();
    }

    /**
     * Queues a scan for writing under topic {@code /scan}, stamped with the current time.
     *
     * @param scan the scan to record
     */
    public void recordScan(RobotIO.Scan scan) {
        record("/scan", System.currentTimeMillis(), scan.toJson());
    }

    /**
     * Queues a pose for writing under topic {@code /odom}, stamped with the current time.
     *
     * @param pose the odometry pose to record
     */
    public void recordPose(RobotIO.Pose pose) {
        record("/odom", System.currentTimeMillis(), pose.toOdometryJson());
    }

    /**
     * Queues one message for writing. Ignored after {@link #close()}.
     *
     * @param topic topic name stored with the line
     * @param receivedMillis receive time in epoch milliseconds, used for replay timing
     * @param msg message body
     */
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
                if (count.incrementAndGet() % 10 == 0) writer.flush();
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        });
    }

    /**
     * Finishes pending writes (waiting up to 5 s) and closes the file. Safe to call more than
     * once.
     */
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

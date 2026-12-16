package examples.robot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * {@link RobotIO} that plays back a session written by {@link SessionRecorder},
 * preserving the original spacing between messages.
 *
 * Use it to develop and test scan-processing code (viewers, collision
 * detection) on a laptop with no robot. A replay cannot react to commands,
 * so velocity requests are ignored.
 */
public final class ReplayRobotIO implements RobotIO {
    private final Path file;
    private final double speed;
    private final boolean loop;
    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final Thread player;
    private volatile boolean running = true;
    private volatile boolean warnedVelocity;

    /**
     * @param path  a session folder or a session.jsonl file
     * @param speed playback rate, 1.0 = real time, 2.0 = twice as fast
     * @param loop  restart from the beginning when the file ends
     */
    public ReplayRobotIO(Path path, double speed, boolean loop) throws IOException {
        this.file = Files.isDirectory(path) ? path.resolve(SessionRecorder.FILE_NAME) : path;
        if (!Files.isRegularFile(file)) {
            throw new IOException("No recording found at " + file);
        }
        if (!(speed > 0)) throw new IllegalArgumentException("speed must be > 0");
        this.speed = speed;
        this.loop = loop;
        this.player = new Thread(this::play, "replay-player");
        this.player.setDaemon(true);
    }

    /** Begins playback. Register listeners first so no scans are missed. */
    public void start() {
        player.start();
    }

    @Override
    public void addScanListener(Consumer<Scan> listener) {
        scanListeners.add(listener);
    }

    @Override
    public void setVelocity(double linear, double angular) {
        if (!warnedVelocity && (linear != 0.0 || angular != 0.0)) {
            warnedVelocity = true;
            System.out.println("Replay ignores velocity commands.");
        }
    }

    @Override
    public String describe() {
        Path folder = file.toAbsolutePath().getParent();
        return "Replay " + (folder != null ? folder.getFileName() : file) + (loop ? " (loop)" : "")
                + (speed != 1.0 ? " x" + speed : "");
    }

    @Override
    public void close() {
        running = false;
        player.interrupt();
    }

    private void play() {
        try {
            do {
                playOnce();
            } while (running && loop);
            if (running) System.out.println("Replay finished.");
        } catch (InterruptedException ex) {
            // close() requested; exit quietly.
        } catch (IOException ex) {
            System.err.println("Replay failed: " + ex.getMessage());
        }
    }

    private void playOnce() throws IOException, InterruptedException {
        long firstRecorded = -1;
        long startWall = System.nanoTime();
        int lineNumber = 0;

        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while (running && (line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) continue;

                JsonNode record;
                try {
                    record = mapper.readTree(line);
                } catch (IOException ex) {
                    // A crash mid-write can leave a truncated last line; skip it.
                    System.err.println("Skipping unreadable line " + lineNumber);
                    continue;
                }

                long t = record.path("t_ms").asLong();
                if (firstRecorded < 0) firstRecorded = t;

                // Sleep until this message's original offset (scaled by speed).
                long dueNanos = startWall + (long) ((t - firstRecorded) * 1_000_000L / speed);
                long waitNanos = dueNanos - System.nanoTime();
                if (waitNanos > 0) Thread.sleep(waitNanos / 1_000_000L, (int) (waitNanos % 1_000_000L));

                if ("/scan".equals(record.path("topic").asText())) {
                    Scan scan = Scan.fromJson(record.path("msg"));
                    for (Consumer<Scan> listener : scanListeners) listener.accept(scan);
                }
            }
        }
    }
}

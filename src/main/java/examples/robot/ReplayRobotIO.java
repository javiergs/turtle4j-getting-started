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
 * {@link RobotIO} that plays back a session written by {@link SessionRecorder}.
 * Messages are delivered on a daemon thread with their original spacing, scaled by a speed factor.
 * {@code /scan} lines go to scan listeners and {@code /odom} lines to pose listeners. Velocity
 * commands are ignored.
 */
public final class ReplayRobotIO implements RobotIO {
    private final Path file;
    private final double speed;
    private final boolean loop;
    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Pose>> poseListeners = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final Thread player;
    private volatile boolean running = true;
    private volatile boolean warnedVelocity;

    /**
     * Prepares a replay. Call {@link #start()} after registering listeners.
     *
     * @param path a session folder or a {@code session.jsonl} file
     * @param speed playback speed factor, 2 plays twice as fast
     * @param loop true to restart from the beginning when the file ends
     * @throws IOException if no recording exists at {@code path}
     * @throws IllegalArgumentException if {@code speed} is not positive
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

    /**
     * Starts playback on the background thread.
     */
    public void start() {
        player.start();
    }

    @Override
    public void addScanListener(Consumer<Scan> listener) {
        scanListeners.add(listener);
    }

    @Override
    public void addPoseListener(Consumer<Pose> listener) {
        poseListeners.add(listener);
    }

    /**
     * Ignores the command and prints a one-time notice for non-zero commands.
     */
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

    /**
     * Stops playback.
     */
    @Override
    public void close() {
        running = false;
        player.interrupt();
    }

    /**
     * Plays the file once, or repeatedly when looping, until closed.
     */
    private void play() {
        try {
            do {
                playOnce();
            } while (running && loop);
            if (running) System.out.println("Replay finished.");
        } catch (InterruptedException ex) {
        } catch (IOException ex) {
            System.err.println("Replay failed: " + ex.getMessage());
        }
    }

    /**
     * Reads the file line by line, sleeping until each message is due, and dispatches it by topic.
     * Unreadable lines are skipped.
     */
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
                    System.err.println("Skipping unreadable line " + lineNumber);
                    continue;
                }

                long t = record.path("t_ms").asLong();
                if (firstRecorded < 0) firstRecorded = t;

                long dueNanos = startWall + (long) ((t - firstRecorded) * 1_000_000L / speed);
                long waitNanos = dueNanos - System.nanoTime();
                if (waitNanos > 0) Thread.sleep(waitNanos / 1_000_000L, (int) (waitNanos % 1_000_000L));

                String topic = record.path("topic").asText();
                if ("/scan".equals(topic)) {
                    Scan scan = Scan.fromJson(record.path("msg"));
                    for (Consumer<Scan> listener : scanListeners) listener.accept(scan);
                } else if ("/odom".equals(topic)) {
                    Pose pose = Pose.fromOdometryJson(record.path("msg"));
                    for (Consumer<Pose> listener : poseListeners) listener.accept(pose);
                }
            }
        }
    }
}

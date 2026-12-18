package autonomy.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for the {@code autonomy.io} package: ROS message conversion and session recording and replay.
 */
class IoTest {

    /**
     * Builds a small scan with one invalid beam of each kind.
     *
     * @param stamp timestamp in epoch milliseconds
     * @return a five-beam scan
     */
    private static RobotIO.Scan sampleScan(long stamp) {
        return new RobotIO.Scan(stamp, "rplidar_link", -1.0, 0.5, 0.15, 12.0,
                new double[] {1.0, Double.NaN, 0.10, 20.0, 2.5});
    }

    /**
     * A scan survives conversion to JSON and back, with invalid ranges still invalid.
     */
    @Test
    void scanJsonRoundTrip() {
        RobotIO.Scan scan = sampleScan(1_797_528_691_401L);
        RobotIO.Scan back = RobotIO.Scan.fromJson(scan.toJson());
        assertEquals(scan.stampMillis(), back.stampMillis());
        assertEquals(scan.frameId(), back.frameId());
        assertEquals(scan.angleMin(), back.angleMin());
        assertEquals(scan.angleIncrement(), back.angleIncrement());
        assertEquals(1.0, back.ranges()[0]);
        assertTrue(Double.isNaN(back.ranges()[1]));
        assertEquals(2.5, back.ranges()[4]);
    }

    /**
     * Beams that are NaN or outside the sensor's range limits are invalid and skipped.
     */
    @Test
    void scanValidity() {
        RobotIO.Scan scan = sampleScan(0);
        assertTrue(scan.isValid(0));
        assertFalse(scan.isValid(1));
        assertFalse(scan.isValid(2));
        assertFalse(scan.isValid(3));
        assertEquals(0, scan.nearestIndex());
        assertEquals(2, scan.points().size());
        assertEquals(0.0, scan.angle(2), 1e-12);
    }

    /**
     * A scan with no valid beams has no nearest return.
     */
    @Test
    void nearestIndexWithoutValidBeams() {
        RobotIO.Scan scan = new RobotIO.Scan(0, "", 0, 0.1, 0.15, 12, new double[] {Double.NaN, 0.01});
        assertEquals(-1, scan.nearestIndex());
    }

    /**
     * A pose survives conversion to an odometry message and back, including the heading.
     */
    @Test
    void poseJsonRoundTrip() {
        for (double theta : new double[] {0.0, 1.2, -2.9, Math.PI - 1e-6}) {
            RobotIO.Pose pose = new RobotIO.Pose(1_797_528_691_349L, 2.61, 10.47, theta);
            RobotIO.Pose back = RobotIO.Pose.fromOdometryJson(pose.toOdometryJson());
            assertEquals(pose.stampMillis(), back.stampMillis());
            assertEquals(pose.x(), back.x(), 1e-12);
            assertEquals(pose.y(), back.y(), 1e-12);
            assertEquals(theta, back.theta(), 1e-9);
        }
    }

    /**
     * Scans and poses written by {@link SessionRecorder} come back unchanged and in order from
     * {@link ReplayRobotIO}.
     *
     * @param dir temporary folder for the recording
     * @throws Exception if recording or replay fails
     */
    @Test
    void recordThenReplay(@TempDir Path dir) throws Exception {
        int count = 20;
        Path folder;
        try (SessionRecorder recorder = new SessionRecorder(dir)) {
            folder = recorder.folder();
            for (int i = 0; i < count; i++) {
                recorder.recordPose(new RobotIO.Pose(i, i * 0.1, -i * 0.05, i * 0.01));
                recorder.recordScan(sampleScan(i));
            }
        }
        assertTrue(Files.isRegularFile(folder.resolve(SessionRecorder.FILE_NAME)));

        List<RobotIO.Scan> scans = new CopyOnWriteArrayList<>();
        List<RobotIO.Pose> poses = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(2 * count);
        ReplayRobotIO replay = new ReplayRobotIO(folder, 100.0, false);
        replay.addScanListener(scan -> {
            scans.add(scan);
            done.countDown();
        });
        replay.addPoseListener(pose -> {
            poses.add(pose);
            done.countDown();
        });
        replay.start();
        assertTrue(done.await(5, TimeUnit.SECONDS), "replay delivered every message");
        replay.close();

        assertEquals(count, scans.size());
        assertEquals(count, poses.size());
        for (int i = 0; i < count; i++) {
            assertEquals(i, scans.get(i).stampMillis());
            assertEquals(i * 0.1, poses.get(i).x(), 1e-12);
            assertEquals(i * 0.01, poses.get(i).theta(), 1e-9);
        }
        assertArrayEquals(new double[] {1.0, 2.5},
                new double[] {scans.get(0).ranges()[0], scans.get(0).ranges()[4]});
    }

    /**
     * Two recorders started in the same second get separate folders.
     *
     * @param dir temporary base folder
     * @throws IOException if a folder cannot be created
     */
    @Test
    void recorderFoldersAreUnique(@TempDir Path dir) throws IOException {
        try (SessionRecorder a = new SessionRecorder(dir); SessionRecorder b = new SessionRecorder(dir)) {
            assertFalse(a.folder().equals(b.folder()));
        }
    }

    /**
     * Replay refuses a missing recording and a non-positive speed.
     *
     * @param dir temporary folder
     * @throws IOException if the test file cannot be written
     */
    @Test
    void replayRejectsBadInput(@TempDir Path dir) throws IOException {
        assertThrows(IOException.class, () -> new ReplayRobotIO(dir.resolve("missing"), 1.0, false));
        Path file = Files.writeString(dir.resolve(SessionRecorder.FILE_NAME), "");
        assertThrows(IllegalArgumentException.class, () -> new ReplayRobotIO(file, 0.0, false));
    }
}

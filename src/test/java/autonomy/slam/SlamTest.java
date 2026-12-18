package autonomy.slam;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import autonomy.io.RobotIO;
import autonomy.sim.SimRobotIO;
import autonomy.sim.SimWorld;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

/**
 * Tests for the {@code autonomy.slam} package: pose algebra, grid updates, scan matching, and SLAM on
 * both a simulated drive and a real robot recording.
 */
class SlamTest {

    private static final String REAL_SESSION = "/sessions/2026-12-17_093131.jsonl.gz";
    private static final double TURTLEBOT_LIDAR_OFFSET = Math.toRadians(90);

    /**
     * Ray-casts a simulated scan in a world, like {@link SimRobotIO} does, but synchronously.
     *
     * @param world world to scan
     * @param pose true robot pose in world coordinates
     * @param random noise source, or null for a noise-free scan
     * @return the scan
     */
    static RobotIO.Scan simScan(SimWorld world, RobotIO.Pose pose, Random random) {
        double[] ranges = new double[SimRobotIO.BEAMS];
        for (int i = 0; i < ranges.length; i++) {
            double angle = pose.theta() + SimRobotIO.ANGLE_MIN + i * SimRobotIO.ANGLE_INCREMENT;
            double d = world.raycast(pose.x(), pose.y(), angle, SimRobotIO.RANGE_MAX);
            ranges[i] = !Double.isFinite(d) ? Double.NaN : d + (random != null ? random.nextGaussian() * 0.01 : 0.0);
        }
        return new RobotIO.Scan(pose.stampMillis(), SimRobotIO.FRAME_ID, SimRobotIO.ANGLE_MIN,
                SimRobotIO.ANGLE_INCREMENT, SimRobotIO.RANGE_MIN, SimRobotIO.RANGE_MAX, ranges);
    }

    /**
     * Returns the heading difference {@code a - b} in degrees, wrapped to [-180, 180].
     *
     * @param a first heading in radians
     * @param b second heading in radians
     * @return absolute difference in degrees
     */
    private static double headingErrorDeg(double a, double b) {
        return Math.abs(Math.toDegrees(Math.atan2(Math.sin(a - b), Math.cos(a - b))));
    }

    /**
     * Composing a transform with its inverse gives the identity, and composition matches hand math.
     */
    @Test
    void composeAndInverse() {
        RobotIO.Pose p = new RobotIO.Pose(7, 1.5, -0.4, 2.0);
        RobotIO.Pose id = SlamMapper.compose(p, SlamMapper.inverse(p));
        assertEquals(0.0, id.x(), 1e-12);
        assertEquals(0.0, id.y(), 1e-12);
        assertEquals(0.0, id.theta(), 1e-12);

        RobotIO.Pose turned = new RobotIO.Pose(0, 1.0, 0.0, Math.PI / 2);
        RobotIO.Pose step = new RobotIO.Pose(3, 1.0, 0.0, 0.0);
        RobotIO.Pose result = SlamMapper.compose(turned, step);
        assertEquals(1.0, result.x(), 1e-12);
        assertEquals(1.0, result.y(), 1e-12);
        assertEquals(Math.PI / 2, result.theta(), 1e-12);
        assertEquals(3, result.stampMillis());
    }

    /**
     * One beam marks its endpoint occupied and the cells before it free; clear resets everything.
     */
    @Test
    void gridMarksHitsAndFreeSpace() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 10.0, SimRobotIO.ROBOT_RADIUS);
        RobotIO.Scan beam = new RobotIO.Scan(0, "", 0.0, 0.01, 0.15, 12.0, new double[] {1.0});
        RobotIO.Pose origin = new RobotIO.Pose(0, 0.0, 0.0, 0.0);
        for (int i = 0; i < 3; i++) grid.integrate(beam, origin, 0.0);

        assertTrue(grid.probability(grid.cellX(1.0), grid.cellY(0.0)) > 0.9);
        assertTrue(grid.probability(grid.cellX(0.5), grid.cellY(0.0)) < 0.3);
        assertEquals(0.5, grid.probability(grid.cellX(0.0), grid.cellY(2.0)), 1e-12);
        assertEquals(0.5, grid.probability(-1, 0), 1e-12);
        assertEquals(3, grid.scansIntegrated());

        grid.clear();
        assertEquals(0, grid.scansIntegrated());
        assertEquals(0.5, grid.probability(grid.cellX(1.0), grid.cellY(0.0)), 1e-12);
    }

    /**
     * A world-to-cell-to-world round trip lands on the cell center.
     */
    @Test
    void cellCoordinates() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 10.0, 0.0);
        assertEquals(200, grid.width());
        assertEquals(-5.0, grid.originX(), 1e-12);
        assertEquals(1.225, grid.worldX(grid.cellX(1.23)), 1e-9);
        assertEquals(-0.025, grid.worldY(grid.cellY(-0.01)), 1e-9);
    }

    /**
     * Given a map of the simulated room, the matcher pulls a wrong guess back to the true pose. Accuracy
     * is limited by the 5 cm grid, so the position must land within one cell; heading is exact.
     */
    @Test
    void matcherRecoversPoseOffset() {
        SimWorld world = SimWorld.defaultRoom();
        OccupancyGrid grid = new OccupancyGrid(0.05, 10.0, SimRobotIO.ROBOT_RADIUS);
        for (int i = 0; i <= 10; i++) {
            RobotIO.Pose p = new RobotIO.Pose(i, -2.2 + i * 0.15, -1.2, 0.0);
            grid.integrate(simScan(world, p, null), p, 0.0);
        }
        RobotIO.Pose truth = new RobotIO.Pose(0, -1.5, -1.0, 0.3);
        RobotIO.Pose guess = new RobotIO.Pose(0, truth.x() + 0.08, truth.y() - 0.05, truth.theta() + Math.toRadians(3));

        ScanMatcher.Result r = new ScanMatcher(0.0, SimRobotIO.ROBOT_RADIUS, 2).match(grid, simScan(world, truth, new Random(1)), guess);

        assertTrue(r.accepted());
        assertTrue(r.score() > r.guessScore());
        assertTrue(r.pose().distanceTo(truth) < grid.resolution(), "position error " + r.pose().distanceTo(truth));
        assertTrue(r.pose().distanceTo(truth) < guess.distanceTo(truth) / 2);
        assertTrue(headingErrorDeg(r.pose().theta(), truth.theta()) < 0.5);
    }

    /**
     * A scan with too few valid beams is rejected and the guess is returned unchanged.
     */
    @Test
    void matcherRejectsEmptyScan() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 10.0, 0.0);
        RobotIO.Scan empty = new RobotIO.Scan(0, "", 0.0, 0.1, 0.15, 12.0, new double[] {Double.NaN, Double.NaN});
        RobotIO.Pose guess = new RobotIO.Pose(0, 1.0, 2.0, 0.5);
        ScanMatcher.Result r = new ScanMatcher(0.0, 0.0, 1).match(grid, empty, guess);
        assertFalse(r.accepted());
        assertEquals(guess, r.pose());
        assertEquals(0, r.beams());
    }

    /**
     * On a scripted drive through the simulated room with drifting odometry, scan matching keeps the
     * pose estimate close to ground truth while odometry alone drifts away.
     */
    @Test
    void slamCorrectsOdometryDrift() {
        SimWorld world = SimWorld.defaultRoom();
        Random random = new Random(3);
        RobotIO.Pose start = new RobotIO.Pose(0, world.startX(), world.startY(), world.startTheta());
        RobotIO.Pose toOdomFrame = SlamMapper.inverse(start);

        List<double[]> moves = new ArrayList<>();
        for (int i = 0; i < 120; i++) moves.add(new double[] {0.02, 0.0});
        for (int i = 0; i < 45; i++) moves.add(new double[] {0.0, Math.toRadians(2)});
        for (int i = 0; i < 60; i++) moves.add(new double[] {0.02, 0.0});

        OccupancyGrid grid = new OccupancyGrid(0.05, 20.0, SimRobotIO.ROBOT_RADIUS);
        SlamMapper mapper = new SlamMapper(grid, 0.0, true);
        RobotIO.Pose truth = start;
        RobotIO.Pose odom = new RobotIO.Pose(0, 0.0, 0.0, 0.0);
        for (int i = 0; i < 6; i++) {
            mapper.onPose(odom);
            mapper.onScan(simScan(world, truth, random));
        }
        long t = 1;
        for (double[] move : moves) {
            truth = SlamMapper.compose(truth, new RobotIO.Pose(t, move[0], 0.0, move[1]));
            double dsOdom = move[0] * 1.02;
            double dThetaOdom = move[1] * 1.03 + Math.abs(move[0]) * 0.02;
            odom = SlamMapper.compose(odom, new RobotIO.Pose(t, dsOdom, 0.0, dThetaOdom));
            mapper.onPose(odom);
            mapper.onScan(simScan(world, truth, random));
            t++;
        }

        RobotIO.Pose truthInOdom = SlamMapper.compose(toOdomFrame, truth);
        double odomError = odom.distanceTo(truthInOdom);
        double slamError = mapper.mapPose().distanceTo(truthInOdom);
        assertTrue(odomError > 0.08, "odometry should drift, got " + odomError);
        assertTrue(slamError < 0.05, "SLAM position error " + slamError);
        assertTrue(slamError < odomError / 2);
        assertTrue(headingErrorDeg(mapper.mapPose().theta(), truthInOdom.theta()) < 1.5);
        assertEquals(0, mapper.rejected());
    }

    /**
     * Replays a real 53 s TurtleBot 4 session through the mapper the same way MapViewer does, and
     * checks that scan matching runs on most scans and never rejects a match.
     *
     * @throws IOException if the recording cannot be read
     */
    @Test
    void realRecordingMatchesCleanly() throws IOException {
        OccupancyGrid grid = new OccupancyGrid(0.05, 40.0, SimRobotIO.ROBOT_RADIUS);
        SlamMapper mapper = new SlamMapper(grid, TURTLEBOT_LIDAR_OFFSET, true);
        ObjectMapper json = new ObjectMapper();
        RobotIO.Pose anchor = null;
        int scans = 0;

        InputStream resource = SlamTest.class.getResourceAsStream(REAL_SESSION);
        assertNotNull(resource, "test recording is on the classpath");
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new GZIPInputStream(resource), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                JsonNode record = json.readTree(line);
                JsonNode msg = record.path("msg");
                switch (record.path("topic").asText()) {
                    case "/odom" -> {
                        RobotIO.Pose raw = RobotIO.Pose.fromOdometryJson(msg);
                        if (anchor == null) anchor = SlamMapper.inverse(raw);
                        mapper.onPose(SlamMapper.compose(anchor, raw));
                    }
                    case "/scan" -> {
                        mapper.onScan(RobotIO.Scan.fromJson(msg));
                        scans++;
                    }
                    default -> { }
                }
            }
        }

        assertEquals(392, scans);
        assertEquals(scans, grid.scansIntegrated());
        assertTrue(mapper.matched() >= 200, "matched " + mapper.matched());
        assertEquals(0, mapper.rejected());
    }
}

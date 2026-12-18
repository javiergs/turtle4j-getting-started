package autonomy.safety;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import autonomy.io.RobotIO;
import autonomy.safety.CollisionDetector.Level;
import autonomy.safety.CollisionDetector.Zone;
import autonomy.sim.SimRobotIO;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Tests for the {@code autonomy.safety} package: zone classification and velocity filtering.
 */
class SafetyTest {

    private static final double R = SimRobotIO.ROBOT_RADIUS;

    /**
     * Builds a 720-beam scan with the real robot's geometry that is empty except for one obstacle.
     *
     * @param lidarDeg direction of the obstacle in the lidar frame, degrees
     * @param range distance to the obstacle in meters, or NaN for an empty scan
     * @return the scan
     */
    static RobotIO.Scan obstacle(double lidarDeg, double range) {
        double[] ranges = new double[SimRobotIO.BEAMS];
        Arrays.fill(ranges, Double.NaN);
        for (int i = 0; i < ranges.length; i++) {
            double a = SimRobotIO.ANGLE_MIN + i * SimRobotIO.ANGLE_INCREMENT;
            double diff = Math.atan2(Math.sin(a - Math.toRadians(lidarDeg)), Math.cos(a - Math.toRadians(lidarDeg)));
            if (Math.abs(diff) < Math.toRadians(2)) ranges[i] = range;
        }
        return new RobotIO.Scan(System.currentTimeMillis(), SimRobotIO.FRAME_ID, SimRobotIO.ANGLE_MIN,
                SimRobotIO.ANGLE_INCREMENT, SimRobotIO.RANGE_MIN, SimRobotIO.RANGE_MAX, ranges);
    }

    /**
     * Angles map to the documented zones, including the wrap-around at the back.
     */
    @Test
    void zoneBoundaries() {
        assertEquals(Zone.FRONT, Zone.of(0));
        assertEquals(Zone.FRONT, Zone.of(Math.toRadians(29.9)));
        assertEquals(Zone.LEFT, Zone.of(Math.toRadians(90)));
        assertEquals(Zone.BACK, Zone.of(Math.toRadians(180)));
        assertEquals(Zone.BACK, Zone.of(Math.toRadians(-180)));
        assertEquals(Zone.RIGHT, Zone.of(Math.toRadians(-90)));
        assertEquals(Zone.FRONT, Zone.of(Math.toRadians(360)));
    }

    /**
     * A scan with no returns is SAFE everywhere.
     */
    @Test
    void emptyScanIsSafe() {
        CollisionDetector.Status s = new CollisionDetector(CollisionDetector.Config.defaults()).update(obstacle(0, Double.NaN));
        for (Zone zone : Zone.values()) assertEquals(Level.SAFE, s.level(zone));
        assertEquals(Level.SAFE, s.worst());
    }

    /**
     * Clearance thresholds produce SAFE, SLOW and STOP, and only in the zone of the obstacle.
     */
    @Test
    void levelsByClearance() {
        assertEquals(Level.SAFE, new CollisionDetector(CollisionDetector.Config.defaults())
                .update(obstacle(0, R + 0.60)).level(Zone.FRONT));
        CollisionDetector.Status slow = new CollisionDetector(CollisionDetector.Config.defaults()).update(obstacle(0, R + 0.30));
        assertEquals(Level.SLOW, slow.level(Zone.FRONT));
        assertEquals(0.30, slow.clearance(Zone.FRONT), 1e-9);
        assertEquals(Level.SAFE, slow.level(Zone.BACK));
        assertEquals(Level.STOP, new CollisionDetector(CollisionDetector.Config.defaults())
                .update(obstacle(0, R + 0.10)).level(Zone.FRONT));
        assertEquals(Level.STOP, new CollisionDetector(CollisionDetector.Config.defaults())
                .update(obstacle(90, R + 0.10)).level(Zone.LEFT));
    }

    /**
     * A zone stays STOP until the clearance exceeds the threshold plus the hysteresis.
     */
    @Test
    void hysteresis() {
        CollisionDetector d = new CollisionDetector(CollisionDetector.Config.defaults());
        assertEquals(Level.STOP, d.update(obstacle(0, R + 0.18)).level(Zone.FRONT));
        assertEquals(Level.STOP, d.update(obstacle(0, R + 0.22)).level(Zone.FRONT));
        assertEquals(Level.SLOW, d.update(obstacle(0, R + 0.26)).level(Zone.FRONT));
        assertEquals(Level.SLOW, d.update(obstacle(0, R + 0.52)).level(Zone.FRONT));
        assertEquals(Level.SAFE, d.update(obstacle(0, R + 0.56)).level(Zone.FRONT));
    }

    /**
     * Returns inside the robot's own radius are ignored as self-hits.
     */
    @Test
    void selfHitsIgnored() {
        CollisionDetector.Status s = new CollisionDetector(CollisionDetector.Config.defaults()).update(obstacle(0, R - 0.01));
        assertEquals(Level.SAFE, s.level(Zone.FRONT));
    }

    /**
     * With the TurtleBot 4's 90 degree offset, lidar angle -90 is robot forward.
     */
    @Test
    void lidarOffset() {
        RobotIO.Scan scan = obstacle(-90, R + 0.10);
        assertEquals(Level.STOP, new CollisionDetector(CollisionDetector.Config.defaults()).update(scan).level(Zone.RIGHT));
        CollisionDetector turned = new CollisionDetector(CollisionDetector.Config.defaults().withLidarOffsetDegrees(90));
        assertEquals(Level.STOP, turned.update(scan).level(Zone.FRONT));
        assertEquals(Level.SAFE, turned.update(scan).level(Zone.RIGHT));
    }

    /**
     * A FRONT STOP blocks forward motion but still allows reversing and turning.
     */
    @Test
    void frontStopBlocksForwardOnly() {
        try (FakeRobot robot = new FakeRobot(); SafeRobotIO safe = guard(robot)) {
            robot.emit(obstacle(0, R + 0.10));
            safe.setVelocity(0.2, 0.0);
            assertEquals(0.0, robot.linear);
            assertEquals("front STOP", safe.lastCommand().reason());
            assertTrue(safe.lastCommand().limited());
            safe.setVelocity(-0.2, 0.0);
            assertEquals(-0.2, robot.linear);
            safe.setVelocity(0.0, 0.8);
            assertEquals(0.8, robot.angular);
            assertFalse(safe.lastCommand().limited());
        }
    }

    /**
     * SLOW zones cap speed toward the obstacle in both directions.
     */
    @Test
    void slowCapsSpeed() {
        try (FakeRobot robot = new FakeRobot(); SafeRobotIO safe = guard(robot)) {
            robot.emit(obstacle(0, R + 0.30));
            safe.setVelocity(0.3, 0.4);
            assertEquals(SafeRobotIO.SLOW_LINEAR, robot.linear);
            assertEquals(0.4, robot.angular);
            assertEquals("front SLOW", safe.lastCommand().reason());
            robot.emit(obstacle(180, R + 0.30));
            safe.setVelocity(-0.3, 0.0);
            assertEquals(-SafeRobotIO.SLOW_LINEAR, robot.linear);
            assertEquals("back SLOW", safe.lastCommand().reason());
        }
    }

    /**
     * Without scans, motion is refused and a robot that was moving gets stopped by the watchdog.
     *
     * @throws InterruptedException if the wait is interrupted
     */
    @Test
    void staleScansStopTheRobot() throws InterruptedException {
        try (FakeRobot robot = new FakeRobot(); SafeRobotIO safe = guard(robot)) {
            robot.emit(obstacle(0, Double.NaN));
            safe.setVelocity(0.2, 0.0);
            assertEquals(0.2, robot.linear);
            Thread.sleep(SafeRobotIO.SCAN_TIMEOUT_MS + 300);
            assertTrue(safe.isStale());
            assertEquals(0.0, robot.linear, "watchdog stopped the robot");
            safe.setVelocity(0.2, 0.0);
            assertEquals(0.0, robot.linear);
            assertEquals("no lidar", safe.lastCommand().reason());
        }
    }

    /**
     * Wraps a fake robot with the default detector.
     *
     * @param robot robot to wrap
     * @return the filtered robot
     */
    private static SafeRobotIO guard(FakeRobot robot) {
        return new SafeRobotIO(robot, new CollisionDetector(CollisionDetector.Config.defaults()));
    }

    /**
     * In-memory {@link RobotIO} that records the last velocity and lets the test push scans.
     */
    private static final class FakeRobot implements RobotIO {
        private final List<Consumer<Scan>> listeners = new CopyOnWriteArrayList<>();
        volatile double linear = Double.NaN;
        volatile double angular = Double.NaN;

        /**
         * Delivers a scan to all listeners.
         *
         * @param scan the scan
         */
        void emit(Scan scan) {
            for (Consumer<Scan> l : listeners) l.accept(scan);
        }

        @Override
        public void addScanListener(Consumer<Scan> listener) {
            listeners.add(listener);
        }

        @Override
        public void setVelocity(double linear, double angular) {
            this.linear = linear;
            this.angular = angular;
        }

        @Override
        public String describe() {
            return "fake";
        }

        @Override
        public void close() {
        }
    }
}

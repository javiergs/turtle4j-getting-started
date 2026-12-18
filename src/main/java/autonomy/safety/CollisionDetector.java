package autonomy.safety;

import autonomy.io.RobotIO;
import autonomy.sim.SimRobotIO;
import java.util.EnumMap;
import java.util.Map;

/**
 * Turns each lidar scan into a per-zone safety level.
 * <p>
 * The area around the robot is split into four {@link Zone}s. For every valid beam the clearance
 * (range minus robot radius) is computed, and the smallest clearance in a zone sets its {@link
 * Level}.
 * Hysteresis keeps levels from flickering at the thresholds. Beams shorter than the robot radius
 * are
 * ignored as self-hits.
 */
public final class CollisionDetector {

    /**
     * Angular sectors around the robot, in degrees relative to robot forward, counter-clockwise
     * positive.
     */
    public enum Zone {
        /**
         * From -30 to 30 degrees.
         */
        FRONT(-30, 30),
        /**
         * From 30 to 150 degrees.
         */
        LEFT(30, 150),
        /**
         * From 150 to 210 degrees.
         */
        BACK(150, 210),
        /**
         * From -150 to -30 degrees.
         */
        RIGHT(-150, -30);

        /**
         * Start of the sector in degrees.
         */
        public final double fromDeg;
        /**
         * End of the sector in degrees.
         */
        public final double toDeg;

        Zone(double fromDeg, double toDeg) {
            this.fromDeg = fromDeg;
            this.toDeg = toDeg;
        }

        /**
         * Finds the zone containing an angle.
         *
         * @param robotAngle angle in radians relative to robot forward
         * @return the zone, BACK for anything outside the other three
         */
        static Zone of(double robotAngle) {
            double deg = Math.toDegrees(Math.atan2(Math.sin(robotAngle), Math.cos(robotAngle)));
            if (deg >= FRONT.fromDeg && deg <= FRONT.toDeg) return FRONT;
            if (deg > LEFT.fromDeg && deg <= LEFT.toDeg) return LEFT;
            if (deg >= RIGHT.fromDeg && deg < RIGHT.toDeg) return RIGHT;
            return BACK;
        }
    }

    /**
     * How close the nearest obstacle in a zone is: SAFE, SLOW (approach carefully) or STOP (too
     * close).
     */
    public enum Level { SAFE, SLOW, STOP }

    /**
     * Detector thresholds.
     *
     * @param robotRadius robot radius in meters, subtracted from each range
     * @param stopClearance clearance in meters below which a zone is STOP
     * @param slowClearance clearance in meters below which a zone is SLOW
     * @param hysteresis extra clearance in meters needed to leave STOP or SLOW
     * @param lidarOffsetRad rotation from lidar angle 0 to robot forward, in radians
     */
    public record Config(double robotRadius,
                         double stopClearance,
                         double slowClearance,
                         double hysteresis,
                         double lidarOffsetRad) {

        /**
         * @return robot radius 0.17 m, STOP below 0.20 m, SLOW below 0.50 m, 5 cm hysteresis, no lidar offset
         */
        public static Config defaults() {
            return new Config(SimRobotIO.ROBOT_RADIUS, 0.20, 0.50, 0.05, 0.0);
        }

        /**
         * Returns a copy with a different lidar mounting offset. The TurtleBot 4 needs 90.
         *
         * @param degrees rotation from lidar angle 0 to robot forward
         * @return a new config
         */
        public Config withLidarOffsetDegrees(double degrees) {
            return new Config(robotRadius, stopClearance, slowClearance, hysteresis, Math.toRadians(degrees));
        }
    }

    /**
     * The result of one {@link #update(RobotIO.Scan)}.
     *
     * @param levels level per zone
     * @param clearance smallest clearance per zone in meters, infinity if the zone is empty
     */
    public record Status(Map<Zone, Level> levels, Map<Zone, Double> clearance) {

        /**
         * Status before any scan has arrived; every zone reports STOP.
         */
        public static final Status UNKNOWN = new Status(Map.of(), Map.of());

        /**
         * @param zone the zone
         * @return its level, STOP if unknown
         */
        public Level level(Zone zone) {
            return levels.getOrDefault(zone, Level.STOP);
        }

        /**
         * @param zone the zone
         * @return its clearance in meters, NaN if unknown
         */
        public double clearance(Zone zone) {
            return clearance.getOrDefault(zone, Double.NaN);
        }

        /**
         * @return the most restrictive level over all zones
         */
        public Level worst() {
            Level worst = Level.SAFE;
            for (Zone zone : Zone.values()) {
                if (level(zone).ordinal() > worst.ordinal()) worst = level(zone);
            }
            return worst;
        }

        /**
         * @return one-line text such as {@code FRONT SAFE 1.20m  LEFT SLOW 0.31m ...}
         */
        public String summary() {
            if (levels.isEmpty()) return "zones: waiting for scan";
            StringBuilder sb = new StringBuilder();
            for (Zone zone : Zone.values()) {
                if (sb.length() > 0) sb.append("  ");
                double c = clearance(zone);
                sb.append(zone).append(' ').append(level(zone));
                if (Double.isFinite(c)) sb.append(String.format(" %.2fm", c));
            }
            return sb.toString();
        }
    }

    private final Config config;
    private final Map<Zone, Level> previous = new EnumMap<>(Zone.class);

    /**
     * @param config thresholds to use
     */
    public CollisionDetector(Config config) {
        this.config = config;
        for (Zone zone : Zone.values()) previous.put(zone, Level.SAFE);
    }

    /**
     * @return the thresholds in use
     */
    public Config config() {
        return config;
    }

    /**
     * Classifies a scan. Keeps the previous levels for hysteresis, so feed scans in order.
     *
     * @param scan the latest scan
     * @return level and clearance per zone
     */
    public synchronized Status update(RobotIO.Scan scan) {
        Map<Zone, Double> clearance = new EnumMap<>(Zone.class);
        for (Zone zone : Zone.values()) clearance.put(zone, Double.POSITIVE_INFINITY);

        double[] ranges = scan.ranges();
        for (int i = 0; i < ranges.length; i++) {
            if (!scan.isValid(i) || ranges[i] < config.robotRadius()) continue;
            Zone zone = Zone.of(scan.angle(i) + config.lidarOffsetRad());
            double c = ranges[i] - config.robotRadius();
            if (c < clearance.get(zone)) clearance.put(zone, c);
        }

        Map<Zone, Level> levels = new EnumMap<>(Zone.class);
        for (Zone zone : Zone.values()) {
            Level level = classify(clearance.get(zone), previous.get(zone));
            levels.put(zone, level);
            previous.put(zone, level);
        }
        return new Status(Map.copyOf(levels), Map.copyOf(clearance));
    }

    /**
     * Picks a level from a clearance, widening the thresholds when the zone was already SLOW or
     * STOP.
     *
     * @param clearance clearance in meters
     * @param prev level from the previous scan
     * @return the new level
     */
    private Level classify(double clearance, Level prev) {
        double stopExit = config.stopClearance() + (prev == Level.STOP ? config.hysteresis() : 0.0);
        double slowExit = config.slowClearance() + (prev != Level.SAFE ? config.hysteresis() : 0.0);
        if (clearance < stopExit) return Level.STOP;
        if (clearance < slowExit) return Level.SLOW;
        return Level.SAFE;
    }
}

package examples.robot;

import java.util.EnumMap;
import java.util.Map;

public final class CollisionDetector {

    public enum Zone {
        FRONT(-30, 30),
        LEFT(30, 150),
        BACK(150, 210),
        RIGHT(-150, -30);

        public final double fromDeg;
        public final double toDeg;

        Zone(double fromDeg, double toDeg) {
            this.fromDeg = fromDeg;
            this.toDeg = toDeg;
        }

        static Zone of(double robotAngle) {
            double deg = Math.toDegrees(Math.atan2(Math.sin(robotAngle), Math.cos(robotAngle)));
            if (deg >= FRONT.fromDeg && deg <= FRONT.toDeg) return FRONT;
            if (deg > LEFT.fromDeg && deg <= LEFT.toDeg) return LEFT;
            if (deg >= RIGHT.fromDeg && deg < RIGHT.toDeg) return RIGHT;
            return BACK;
        }
    }

    public enum Level { SAFE, SLOW, STOP }

    public record Config(double robotRadius,
                         double stopClearance,
                         double slowClearance,
                         double hysteresis,
                         double lidarOffsetRad) {

        public static Config defaults() {
            return new Config(SimRobotIO.ROBOT_RADIUS, 0.20, 0.50, 0.05, 0.0);
        }

        public Config withLidarOffsetDegrees(double degrees) {
            return new Config(robotRadius, stopClearance, slowClearance, hysteresis, Math.toRadians(degrees));
        }
    }

    public record Status(Map<Zone, Level> levels, Map<Zone, Double> clearance) {

        public static final Status UNKNOWN = new Status(Map.of(), Map.of());

        public Level level(Zone zone) {
            return levels.getOrDefault(zone, Level.STOP);
        }

        public double clearance(Zone zone) {
            return clearance.getOrDefault(zone, Double.NaN);
        }

        public Level worst() {
            Level worst = Level.SAFE;
            for (Zone zone : Zone.values()) {
                if (level(zone).ordinal() > worst.ordinal()) worst = level(zone);
            }
            return worst;
        }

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

    public CollisionDetector(Config config) {
        this.config = config;
        for (Zone zone : Zone.values()) previous.put(zone, Level.SAFE);
    }

    public Config config() {
        return config;
    }

    public synchronized Status update(RobotIO.Scan scan) {
        Map<Zone, Double> clearance = new EnumMap<>(Zone.class);
        for (Zone zone : Zone.values()) clearance.put(zone, Double.POSITIVE_INFINITY);

        double[] ranges = scan.ranges();
        for (int i = 0; i < ranges.length; i++) {
            if (!scan.isValid(i) || ranges[i] < SimRobotIO.SELF_FILTER_RANGE) continue;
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

    private Level classify(double clearance, Level prev) {
        double stopExit = config.stopClearance() + (prev == Level.STOP ? config.hysteresis() : 0.0);
        double slowExit = config.slowClearance() + (prev != Level.SAFE ? config.hysteresis() : 0.0);
        if (clearance < stopExit) return Level.STOP;
        if (clearance < slowExit) return Level.SLOW;
        return Level.SAFE;
    }
}

package examples.robot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One robot, regardless of where its data comes from.
 *
 * Application code (viewers, collision detection, mapping) talks only to
 * this interface, so the same code runs against the physical TurtleBot 4
 * ({@link RosRobotIO}), a recorded session ({@link ReplayRobotIO}), or a
 * pure-Java simulator.
 *
 * Listeners are called on the implementation's own thread, never on the
 * Swing EDT. Hand results to the EDT with SwingUtilities.invokeLater.
 */
public interface RobotIO extends AutoCloseable {

    /** Registers a callback invoked for every incoming lidar scan. */
    void addScanListener(Consumer<Scan> listener);

    /**
     * Requests a body velocity.
     *
     * @param linear  forward speed in m/s (positive = forward)
     * @param angular turn rate in rad/s (positive = counter-clockwise / left)
     */
    void setVelocity(double linear, double angular);

    /** Requests zero velocity. A request, not a safety guarantee. */
    default void stop() {
        setVelocity(0.0, 0.0);
    }

    /** Short human-readable label, e.g. "ROS ws://..." or "Replay ...". */
    String describe();

    @Override
    void close();

    /**
     * One lidar scan, mirroring sensor_msgs/msg/LaserScan.
     *
     * Invalid beams (no return, out of range, non-numeric) are stored as NaN
     * so beam indices, and therefore angles, stay aligned with the original
     * message.
     *
     * @param stampMillis    sensor timestamp in epoch milliseconds
     * @param frameId        coordinate frame of the scanner, e.g. rplidar_link
     * @param angleMin       angle of beam 0 in radians (0 = +x, CCW positive)
     * @param angleIncrement angle between consecutive beams in radians
     * @param rangeMin       minimum valid distance in meters
     * @param rangeMax       maximum valid distance in meters
     * @param ranges         distance per beam in meters, NaN when invalid
     */
    record Scan(long stampMillis,
                String frameId,
                double angleMin,
                double angleIncrement,
                double rangeMin,
                double rangeMax,
                double[] ranges) {

        /** Angle of beam {@code i} in radians. */
        public double angle(int i) {
            return angleMin + i * angleIncrement;
        }

        /** True when beam {@code i} holds a usable measurement. */
        public boolean isValid(int i) {
            double d = ranges[i];
            return Double.isFinite(d) && d >= rangeMin && d <= rangeMax;
        }

        /** Valid returns as (x, y) meters in the scanner frame. */
        public List<Point2D.Double> points() {
            List<Point2D.Double> points = new ArrayList<>(ranges.length);
            for (int i = 0; i < ranges.length; i++) {
                if (!isValid(i)) continue;
                double a = angle(i);
                points.add(new Point2D.Double(ranges[i] * Math.cos(a), ranges[i] * Math.sin(a)));
            }
            return points;
        }

        /** Index of the closest valid beam, or -1 when no beam is valid. */
        public int nearestIndex() {
            int best = -1;
            for (int i = 0; i < ranges.length; i++) {
                if (isValid(i) && (best < 0 || ranges[i] < ranges[best])) best = i;
            }
            return best;
        }

        /** Parses a rosbridge sensor_msgs/msg/LaserScan JSON message. */
        public static Scan fromJson(JsonNode msg) {
            JsonNode stamp = msg.path("header").path("stamp");
            long millis = stamp.path("sec").asLong() * 1000L
                    + stamp.path("nanosec").asLong() / 1_000_000L;

            JsonNode array = msg.path("ranges");
            double[] ranges = new double[array.size()];
            for (int i = 0; i < ranges.length; i++) {
                JsonNode sample = array.get(i);
                ranges[i] = sample.isNumber() ? sample.asDouble() : Double.NaN;
            }

            return new Scan(millis,
                    msg.path("header").path("frame_id").asText(""),
                    msg.path("angle_min").asDouble(),
                    msg.path("angle_increment").asDouble(),
                    msg.path("range_min").asDouble(),
                    msg.path("range_max").asDouble(),
                    ranges);
        }

        /**
         * Serializes back to the LaserScan JSON shape, so recordings made
         * from any RobotIO (real or simulated) can be replayed identically.
         * Non-finite ranges are written as null.
         */
        public ObjectNode toJson() {
            JsonNodeFactory f = JsonNodeFactory.instance;
            ObjectNode msg = f.objectNode();

            ObjectNode header = msg.putObject("header");
            ObjectNode stamp = header.putObject("stamp");
            stamp.put("sec", Math.floorDiv(stampMillis, 1000L));
            stamp.put("nanosec", Math.floorMod(stampMillis, 1000L) * 1_000_000L);
            header.put("frame_id", frameId);

            msg.put("angle_min", angleMin);
            msg.put("angle_max", angle(Math.max(0, ranges.length - 1)));
            msg.put("angle_increment", angleIncrement);
            msg.put("range_min", rangeMin);
            msg.put("range_max", rangeMax);

            ArrayNode array = msg.putArray("ranges");
            for (double d : ranges) {
                if (Double.isFinite(d)) array.add(d); else array.addNull();
            }
            return msg;
        }
    }
}

package autonomy.io;

import autonomy.safety.SafeRobotIO;
import autonomy.sim.SimRobotIO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Hardware abstraction for a lidar-equipped differential-drive robot.
 * Application code (viewers, mapping, exploration) talks only to this interface, so the same code
 * runs
 * against the real TurtleBot 4 ({@link RosRobotIO}), the Java simulator ({@link SimRobotIO}), or a
 * recorded session ({@link ReplayRobotIO}). {@link SafeRobotIO} wraps any implementation with
 * collision
 * filtering.
 * <p>
 * Listeners are called on a background thread, never on the Swing event thread.
 */
public interface RobotIO extends AutoCloseable {

    /**
     * Registers a callback that receives every lidar scan.
     *
     * @param listener called once per scan, on a background thread
     */
    void addScanListener(Consumer<Scan> listener);

    /**
     * Registers a callback that receives odometry poses. The default implementation ignores the
     * listener,
     * for sources that have no odometry.
     *
     * @param listener called once per odometry message, on a background thread
     */
    default void addPoseListener(Consumer<Pose> listener) {
    }

    /**
     * Commands a body velocity. Implementations clamp to their own limits and may ignore the
     * command.
     *
     * @param linear forward speed in m/s, negative to reverse
     * @param angular turn rate in rad/s, counter-clockwise positive
     */
    void setVelocity(double linear, double angular);

    /**
     * Commands zero linear and angular velocity.
     */
    default void stop() {
        setVelocity(0.0, 0.0);
    }

    /**
     * Returns a short human-readable description of the source, shown in window titles and logs.
     *
     * @return description such as {@code "SIM default-room"} or {@code "ROS ws://... /scan"}
     */
    String describe();

    /**
     * Stops background work and releases the connection. Does not throw checked exceptions.
     */
    @Override
    void close();

    /**
     * A planar robot pose, mirroring the 2D part of {@code nav_msgs/msg/Odometry}.
     *
     * @param stampMillis message timestamp in epoch milliseconds
     * @param x position in meters
     * @param y position in meters
     * @param theta heading in radians, counter-clockwise from the x axis
     */
    record Pose(long stampMillis, double x, double y, double theta) {

        /**
         * Parses a rosbridge {@code nav_msgs/msg/Odometry} message. Yaw is extracted from the
         * orientation
         * quaternion.
         *
         * @param msg the {@code msg} field of a rosbridge message or a recorded line
         * @return the planar pose
         */
        public static Pose fromOdometryJson(JsonNode msg) {
            JsonNode stamp = msg.path("header").path("stamp");
            long millis = stamp.path("sec").asLong() * 1000L
                    + stamp.path("nanosec").asLong() / 1_000_000L;
            JsonNode pose = msg.path("pose").path("pose");
            JsonNode q = pose.path("orientation");
            double qx = q.path("x").asDouble();
            double qy = q.path("y").asDouble();
            double qz = q.path("z").asDouble();
            double qw = q.path("w").asDouble(1.0);
            double yaw = Math.atan2(2.0 * (qw * qz + qx * qy), 1.0 - 2.0 * (qy * qy + qz * qz));
            return new Pose(millis,
                    pose.path("position").path("x").asDouble(),
                    pose.path("position").path("y").asDouble(),
                    yaw);
        }

        /**
         * Serializes this pose as a {@code nav_msgs/msg/Odometry} JSON message in the {@code odom}
         * frame, the
         * inverse of {@link #fromOdometryJson(JsonNode)}.
         *
         * @return a new JSON object
         */
        public ObjectNode toOdometryJson() {
            JsonNodeFactory f = JsonNodeFactory.instance;
            ObjectNode msg = f.objectNode();
            ObjectNode header = msg.putObject("header");
            ObjectNode stamp = header.putObject("stamp");
            stamp.put("sec", Math.floorDiv(stampMillis, 1000L));
            stamp.put("nanosec", Math.floorMod(stampMillis, 1000L) * 1_000_000L);
            header.put("frame_id", "odom");
            msg.put("child_frame_id", "base_link");
            ObjectNode pose = msg.putObject("pose").putObject("pose");
            ObjectNode position = pose.putObject("position");
            position.put("x", x);
            position.put("y", y);
            position.put("z", 0.0);
            ObjectNode orientation = pose.putObject("orientation");
            orientation.put("x", 0.0);
            orientation.put("y", 0.0);
            orientation.put("z", Math.sin(theta / 2.0));
            orientation.put("w", Math.cos(theta / 2.0));
            return msg;
        }

        /**
         * Returns the straight-line distance between the positions of two poses, ignoring heading.
         *
         * @param other the other pose
         * @return distance in meters
         */
        public double distanceTo(Pose other) {
            return Math.hypot(x - other.x, y - other.y);
        }
    }

    /**
     * One lidar sweep, mirroring {@code sensor_msgs/msg/LaserScan}. Invalid beams are stored as
     * {@code NaN} or infinity.
     *
     * @param stampMillis message timestamp in epoch milliseconds
     * @param frameId sensor frame, {@code rplidar_link} on the TurtleBot 4
     * @param angleMin angle of beam 0 in radians, in the sensor frame
     * @param angleIncrement angle between consecutive beams in radians
     * @param rangeMin shortest valid range in meters
     * @param rangeMax longest valid range in meters
     * @param ranges measured distance per beam in meters
     */
    record Scan(long stampMillis,
                String frameId,
                double angleMin,
                double angleIncrement,
                double rangeMin,
                double rangeMax,
                double[] ranges) {

        /**
         * Returns the angle of a beam in the sensor frame.
         *
         * @param i beam index
         * @return angle in radians
         */
        public double angle(int i) {
            return angleMin + i * angleIncrement;
        }

        /**
         * Tells whether a beam holds a finite range inside {@code [rangeMin, rangeMax]}.
         *
         * @param i beam index
         * @return true if the beam can be used
         */
        public boolean isValid(int i) {
            double d = ranges[i];
            return Double.isFinite(d) && d >= rangeMin && d <= rangeMax;
        }

        /**
         * Converts all valid beams to Cartesian points in the sensor frame.
         *
         * @return points in meters, x forward along angle 0
         */
        public List<Point2D.Double> points() {
            List<Point2D.Double> points = new ArrayList<>(ranges.length);
            for (int i = 0; i < ranges.length; i++) {
                if (!isValid(i)) continue;
                double a = angle(i);
                points.add(new Point2D.Double(ranges[i] * Math.cos(a), ranges[i] * Math.sin(a)));
            }
            return points;
        }

        /**
         * Finds the valid beam with the shortest range.
         *
         * @return beam index, or -1 if no beam is valid
         */
        public int nearestIndex() {
            int best = -1;
            for (int i = 0; i < ranges.length; i++) {
                if (isValid(i) && (best < 0 || ranges[i] < ranges[best])) best = i;
            }
            return best;
        }

        /**
         * Parses a rosbridge {@code sensor_msgs/msg/LaserScan} message. JSON {@code null} ranges
         * become
         * {@code NaN}.
         *
         * @param msg the {@code msg} field of a rosbridge message or a recorded line
         * @return the scan
         */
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
         * Serializes this scan as a {@code sensor_msgs/msg/LaserScan} JSON message, the inverse of
         * {@link #fromJson(JsonNode)}. Non-finite ranges are written as {@code null}.
         *
         * @return a new JSON object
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

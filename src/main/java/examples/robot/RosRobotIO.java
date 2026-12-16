package examples.robot;

import com.javiergs.turtle4j.RosbridgeConnection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * {@link RobotIO} backed by a live rosbridge connection (physical TurtleBot 4,
 * or any ROS 2 system publishing LaserScan and accepting Twist).
 *
 * Velocity requests are clamped to conservative limits. This is a
 * convenience, not a safety system: keep the robot supervised and keep a
 * physical stop within reach.
 */
public final class RosRobotIO implements RobotIO {
    /** Conservative caps for indoor testing on the physical robot. */
    public static final double MAX_LINEAR = 0.3;   // m/s
    public static final double MAX_ANGULAR = 1.0;  // rad/s

    private final RosbridgeConnection connection;
    private final String endpoint;
    private final String scanTopic;
    private final String cmdVelTopic;
    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private volatile boolean commanded;

    private RosRobotIO(RosbridgeConnection connection, String endpoint,
                       String scanTopic, String cmdVelTopic) {
        this.connection = connection;
        this.endpoint = endpoint;
        this.scanTopic = scanTopic;
        this.cmdVelTopic = cmdVelTopic;
    }

    /**
     * Connects to rosbridge and subscribes to the scan topic.
     *
     * @param endpoint    e.g. ws://192.168.185.3:9090
     * @param scanTopic   e.g. /scan
     * @param cmdVelTopic e.g. /cmd_vel_unstamped (TurtleBot 4) or /cmd_vel
     */
    public static RosRobotIO connect(String endpoint, String scanTopic, String cmdVelTopic)
            throws Exception {
        RosbridgeConnection connection = new RosbridgeConnection(endpoint);
        connection.connect();
        RosRobotIO io = new RosRobotIO(connection, endpoint, scanTopic, cmdVelTopic);
        try {
            connection.subscribe(scanTopic, "sensor_msgs/msg/LaserScan", msg -> {
                Scan scan = Scan.fromJson(msg);
                for (Consumer<Scan> listener : io.scanListeners) listener.accept(scan);
            });
        } catch (RuntimeException ex) {
            connection.close();
            throw ex;
        }
        return io;
    }

    @Override
    public void addScanListener(Consumer<Scan> listener) {
        scanListeners.add(listener);
    }

    @Override
    public void setVelocity(double linear, double angular) {
        commanded = true;
        double v = clamp(linear, MAX_LINEAR);
        double w = clamp(angular, MAX_ANGULAR);
        connection.publish(cmdVelTopic, "geometry_msgs/msg/Twist", Map.of(
                "linear", Map.of("x", v, "y", 0.0, "z", 0.0),
                "angular", Map.of("x", 0.0, "y", 0.0, "z", w)));
    }

    @Override
    public String describe() {
        return "ROS " + endpoint + " " + scanTopic;
    }

    /**
     * Closes the connection. Sends a final stop only if this instance ever
     * commanded motion, so read-only viewers never publish to the robot.
     */
    @Override
    public void close() {
        if (commanded) {
            try {
                stop();
            } catch (RuntimeException ex) {
                System.err.println("Stop on close failed: " + ex.getMessage());
            }
        }
        connection.close();
    }

    private static double clamp(double value, double limit) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(-limit, Math.min(limit, value));
    }
}

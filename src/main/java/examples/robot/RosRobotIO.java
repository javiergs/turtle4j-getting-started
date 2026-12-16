package examples.robot;

import com.javiergs.turtle4j.RosbridgeConnection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class RosRobotIO implements RobotIO {
    public static final double MAX_LINEAR = 0.3;
    public static final double MAX_ANGULAR = 1.0;

    private final RosbridgeConnection connection;
    private final String endpoint;
    private final String scanTopic;
    private final String cmdVelTopic;
    public static final String ODOM_TOPIC = "/odom";

    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Pose>> poseListeners = new CopyOnWriteArrayList<>();
    private volatile boolean commanded;
    private boolean odomSubscribed;

    private RosRobotIO(RosbridgeConnection connection, String endpoint,
                       String scanTopic, String cmdVelTopic) {
        this.connection = connection;
        this.endpoint = endpoint;
        this.scanTopic = scanTopic;
        this.cmdVelTopic = cmdVelTopic;
    }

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
    public synchronized void addPoseListener(Consumer<Pose> listener) {
        poseListeners.add(listener);
        if (odomSubscribed) return;
        connection.subscribe(ODOM_TOPIC, "nav_msgs/msg/Odometry", msg -> {
            Pose pose = Pose.fromOdometryJson(msg);
            for (Consumer<Pose> l : poseListeners) l.accept(pose);
        });
        odomSubscribed = true;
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

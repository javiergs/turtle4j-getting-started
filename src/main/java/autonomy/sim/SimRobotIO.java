package autonomy.sim;

import autonomy.io.RobotIO;
import autonomy.io.RosRobotIO;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Pure-Java stand-in for the TurtleBot 4, implementing {@link RobotIO} inside a {@link SimWorld}.
 * <p>
 * A 50 Hz loop integrates differential-drive motion, blocks motion into walls, publishes drifting
 * odometry at 25 Hz, and publishes a 720-beam lidar scan at 10 Hz with the real robot's geometry,
 * 1 cm
 * range noise and 3% dropouts. The robot stops if no velocity command arrives for 0.5 s. Odometry
 * starts at (0, 0, 0) and has 1% distance error, 3% turn error and heading drift, so mapping code
 * sees
 * realistic drift; {@link #truePose()} gives ground truth for evaluation.
 */
public final class SimRobotIO implements RobotIO {
    /**
     * TurtleBot 4 footprint radius in meters, used across the project for clearance and self-hit
     * filtering.
     */
    public static final double ROBOT_RADIUS = 0.17;
    /**
     * Beams per simulated scan, matching the real RPLIDAR.
     */
    public static final int BEAMS = 720;
    /**
     * Angle of beam 0 in radians, copied from the real robot.
     */
    public static final double ANGLE_MIN = -3.1241393089294434;
    /**
     * Angle between beams in radians, copied from the real robot.
     */
    public static final double ANGLE_INCREMENT = 0.008714509196579456;
    /**
     * Shortest valid lidar range in meters.
     */
    public static final double RANGE_MIN = 0.15;
    /**
     * Longest valid lidar range in meters.
     */
    public static final double RANGE_MAX = 12.0;
    /**
     * Frame id written into simulated scans.
     */
    public static final String FRAME_ID = "rplidar_link";

    private static final int TICK_MS = 20;
    private static final int SCAN_EVERY_TICKS = 5;
    private static final int ODOM_EVERY_TICKS = 2;
    private static final long COMMAND_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
    private static final double RANGE_NOISE = 0.01;
    private static final double DROPOUT = 0.03;
    private static final double ODOM_LINEAR_SCALE = 1.01;
    private static final double ODOM_ANGULAR_SCALE = 1.03;
    private static final double ODOM_HEADING_DRIFT_PER_METER = 0.02;
    private static final double ODOM_NOISE = 0.03;

    /**
     * A simulated scan together with the true pose it was taken from.
     *
     * @param scan the scan as published
     * @param pose ground-truth pose in world coordinates
     */
    public record PosedScan(Scan scan, Pose pose) { }

    private final SimWorld world;
    private final Random random;
    private final Pose start;
    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Pose>> poseListeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sim-robot");
        t.setDaemon(true);
        return t;
    });

    private volatile Pose pose;
    private volatile Pose odom = new Pose(0L, 0.0, 0.0, 0.0);
    private volatile PosedScan lastScan;
    private volatile boolean bumped;
    private volatile double cmdLinear;
    private volatile double cmdAngular;
    private volatile long lastCommandNanos = System.nanoTime() - COMMAND_TIMEOUT_NANOS - 1;
    private long ticks;
    private boolean started;

    /**
     * Creates a simulator with an unseeded random source.
     *
     * @param world world to drive in
     */
    public SimRobotIO(SimWorld world) {
        this(world, new Random());
    }

    /**
     * Creates a simulator with a given random source, for reproducible runs.
     *
     * @param world world to drive in
     * @param random source of sensor and odometry noise
     */
    public SimRobotIO(SimWorld world, Random random) {
        this.world = world;
        this.random = random;
        this.start = new Pose(0L, world.startX(), world.startY(), world.startTheta());
        this.pose = start;
    }

    /**
     * Starts the simulation loop. Calling it again has no effect.
     */
    public synchronized void start() {
        if (started) return;
        started = true;
        scheduler.scheduleAtFixedRate(this::tick, 0, TICK_MS, TimeUnit.MILLISECONDS);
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
     * Sets the commanded velocity, clamped to the real robot's limits. The command expires after
     * 0.5 s.
     */
    @Override
    public void setVelocity(double linear, double angular) {
        cmdLinear = clamp(linear, RosRobotIO.MAX_LINEAR);
        cmdAngular = clamp(angular, RosRobotIO.MAX_ANGULAR);
        lastCommandNanos = System.nanoTime();
    }

    @Override
    public String describe() {
        return "SIM " + world.name();
    }

    /**
     * Stops the simulation loop.
     */
    @Override
    public void close() {
        scheduler.shutdownNow();
    }

    /**
     * @return the world being simulated
     */
    public SimWorld world() {
        return world;
    }

    /**
     * @return ground-truth pose in world coordinates
     */
    public Pose truePose() {
        return pose;
    }

    /**
     * @return current drifting odometry pose, in the odometry frame
     */
    public Pose odomPose() {
        return odom;
    }

    /**
     * Returns the ground-truth pose expressed in the odometry frame (relative to the start pose),
     * so it
     * can be compared directly with odometry and map poses.
     *
     * @return ground truth relative to the start pose
     */
    public Pose trueRelativePose() {
        Pose p = pose;
        double dx = p.x() - start.x();
        double dy = p.y() - start.y();
        double c = Math.cos(-start.theta());
        double s = Math.sin(-start.theta());
        return new Pose(p.stampMillis(), c * dx - s * dy, s * dx + c * dy, normalize(p.theta() - start.theta()));
    }

    /**
     * @return the most recent scan with its true pose, or null before the first scan
     */
    public PosedScan lastScan() {
        return lastScan;
    }

    /**
     * @return true if the last forward or reverse motion was blocked by a wall
     */
    public boolean isBumped() {
        return bumped;
    }

    /**
     * Runs one simulation step and publishes odometry and scans on their schedules.
     */
    private void tick() {
        try {
            step(TICK_MS / 1000.0);
            ticks++;
            if (ticks % ODOM_EVERY_TICKS == 0) publishOdom();
            if (ticks % SCAN_EVERY_TICKS == 0) publishScan();
        } catch (RuntimeException ex) {
            System.err.println("Simulation step failed: " + ex);
        }
    }

    /**
     * Advances the true pose by one time step, cancelling translation that would hit a wall, and
     * feeds the
     * same motion into the odometry model.
     *
     * @param dt step length in seconds
     */
    private void step(double dt) {
        boolean timedOut = System.nanoTime() - lastCommandNanos > COMMAND_TIMEOUT_NANOS;
        double v = timedOut ? 0.0 : cmdLinear;
        double w = timedOut ? 0.0 : cmdAngular;
        long now = System.currentTimeMillis();

        Pose p = pose;
        double heading = p.theta() + w * dt / 2.0;
        double nx = p.x() + v * Math.cos(heading) * dt;
        double ny = p.y() + v * Math.sin(heading) * dt;
        double theta = normalize(p.theta() + w * dt);

        double ds = v * dt;
        if (v != 0.0 && world.collides(nx, ny, ROBOT_RADIUS)) {
            bumped = true;
            ds = 0.0;
            pose = new Pose(now, p.x(), p.y(), theta);
        } else {
            if (v != 0.0) bumped = false;
            pose = new Pose(now, nx, ny, theta);
        }
        integrateOdom(ds, w * dt, now);
    }

    /**
     * Applies one motion increment to the odometry pose with scale error, noise and heading drift.
     *
     * @param ds distance actually travelled in meters
     * @param dTheta rotation actually turned in radians
     * @param now timestamp for the new pose
     */
    private void integrateOdom(double ds, double dTheta, long now) {
        if (ds == 0.0 && dTheta == 0.0) return;
        double dsOdom = ds * ODOM_LINEAR_SCALE * (1.0 + random.nextGaussian() * ODOM_NOISE);
        double dThetaOdom = dTheta * ODOM_ANGULAR_SCALE * (1.0 + random.nextGaussian() * ODOM_NOISE)
                + Math.abs(ds) * ODOM_HEADING_DRIFT_PER_METER;
        Pose o = odom;
        double heading = o.theta() + dThetaOdom / 2.0;
        odom = new Pose(now,
                o.x() + dsOdom * Math.cos(heading),
                o.y() + dsOdom * Math.sin(heading),
                normalize(o.theta() + dThetaOdom));
    }

    /**
     * Sends the current odometry pose to pose listeners.
     */
    private void publishOdom() {
        Pose o = new Pose(System.currentTimeMillis(), odom.x(), odom.y(), odom.theta());
        for (Consumer<Pose> listener : poseListeners) listener.accept(o);
    }

    /**
     * Ray-casts a noisy scan from the true pose and sends it to scan listeners.
     */
    private void publishScan() {
        Pose p = pose;
        double[] ranges = new double[BEAMS];
        for (int i = 0; i < BEAMS; i++) {
            double angle = p.theta() + ANGLE_MIN + i * ANGLE_INCREMENT;
            double d = world.raycast(p.x(), p.y(), angle, RANGE_MAX);
            if (!Double.isFinite(d) || random.nextDouble() < DROPOUT) {
                ranges[i] = Double.POSITIVE_INFINITY;
            } else {
                ranges[i] = d + random.nextGaussian() * RANGE_NOISE;
            }
        }
        Scan scan = new Scan(System.currentTimeMillis(), FRAME_ID,
                ANGLE_MIN, ANGLE_INCREMENT, RANGE_MIN, RANGE_MAX, ranges);
        lastScan = new PosedScan(scan, p);
        for (Consumer<Scan> listener : scanListeners) listener.accept(scan);
    }

    private static double normalize(double angle) {
        return Math.atan2(Math.sin(angle), Math.cos(angle));
    }

    private static double clamp(double value, double limit) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(-limit, Math.min(limit, value));
    }
}

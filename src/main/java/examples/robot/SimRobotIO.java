package examples.robot;

import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class SimRobotIO implements RobotIO {
    public static final double ROBOT_RADIUS = 0.17;
    public static final double SELF_FILTER_RANGE = 0.22;
    public static final int BEAMS = 720;
    public static final double ANGLE_MIN = -3.1241393089294434;
    public static final double ANGLE_INCREMENT = 0.008714509196579456;
    public static final double RANGE_MIN = 0.15;
    public static final double RANGE_MAX = 12.0;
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

    public SimRobotIO(SimWorld world) {
        this(world, new Random());
    }

    public SimRobotIO(SimWorld world, Random random) {
        this.world = world;
        this.random = random;
        this.start = new Pose(0L, world.startX(), world.startY(), world.startTheta());
        this.pose = start;
    }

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

    @Override
    public void close() {
        scheduler.shutdownNow();
    }

    public SimWorld world() {
        return world;
    }

    public Pose truePose() {
        return pose;
    }

    public Pose odomPose() {
        return odom;
    }

    public Pose trueRelativePose() {
        Pose p = pose;
        double dx = p.x() - start.x();
        double dy = p.y() - start.y();
        double c = Math.cos(-start.theta());
        double s = Math.sin(-start.theta());
        return new Pose(p.stampMillis(), c * dx - s * dy, s * dx + c * dy, normalize(p.theta() - start.theta()));
    }

    public PosedScan lastScan() {
        return lastScan;
    }

    public boolean isBumped() {
        return bumped;
    }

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

    private void publishOdom() {
        Pose o = new Pose(System.currentTimeMillis(), odom.x(), odom.y(), odom.theta());
        for (Consumer<Pose> listener : poseListeners) listener.accept(o);
    }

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

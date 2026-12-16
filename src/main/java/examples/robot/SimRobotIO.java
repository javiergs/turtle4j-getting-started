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
    public static final int BEAMS = 720;
    public static final double ANGLE_MIN = -3.1241393089294434;
    public static final double ANGLE_INCREMENT = 0.008714509196579456;
    public static final double RANGE_MIN = 0.15;
    public static final double RANGE_MAX = 12.0;
    public static final String FRAME_ID = "rplidar_link";

    private static final int TICK_MS = 20;
    private static final int SCAN_EVERY_TICKS = 5;
    private static final long COMMAND_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
    private static final double RANGE_NOISE = 0.01;
    private static final double DROPOUT = 0.03;

    public record Pose(double x, double y, double theta) { }

    public record PosedScan(Scan scan, Pose pose) { }

    private final SimWorld world;
    private final Random random;
    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sim-robot");
        t.setDaemon(true);
        return t;
    });

    private volatile Pose pose;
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
        this.pose = new Pose(world.startX(), world.startY(), world.startTheta());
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

    public PosedScan lastScan() {
        return lastScan;
    }

    public boolean isBumped() {
        return bumped;
    }

    private void tick() {
        try {
            step(TICK_MS / 1000.0);
            if (++ticks % SCAN_EVERY_TICKS == 0) publishScan();
        } catch (RuntimeException ex) {
            System.err.println("Simulation step failed: " + ex);
        }
    }

    private void step(double dt) {
        boolean timedOut = System.nanoTime() - lastCommandNanos > COMMAND_TIMEOUT_NANOS;
        double v = timedOut ? 0.0 : cmdLinear;
        double w = timedOut ? 0.0 : cmdAngular;

        Pose p = pose;
        double heading = p.theta() + w * dt / 2.0;
        double nx = p.x() + v * Math.cos(heading) * dt;
        double ny = p.y() + v * Math.sin(heading) * dt;
        double theta = normalize(p.theta() + w * dt);

        if (v != 0.0 && world.collides(nx, ny, ROBOT_RADIUS)) {
            bumped = true;
            pose = new Pose(p.x(), p.y(), theta);
        } else {
            if (v != 0.0) bumped = false;
            pose = new Pose(nx, ny, theta);
        }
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

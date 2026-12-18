package autonomy.safety;

import autonomy.io.RobotIO;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Collision-filtering {@link RobotIO} wrapper.
 * <p>
 * Every scan from the wrapped robot updates a {@link CollisionDetector}. Velocity commands are
 * then
 * filtered: FRONT gates forward motion and BACK gates reverse (SLOW caps speed at
 * {@link #SLOW_LINEAR}, STOP zeroes it), while turning in place is never blocked. If no scan
 * arrives
 * for {@link #SCAN_TIMEOUT_MS}, all motion is refused and a watchdog stops the robot.
 * <p>
 * This is a convenience, not a certified safety system.
 */
public final class SafeRobotIO implements RobotIO {
    /**
     * Speed cap in m/s toward a zone that is SLOW.
     */
    public static final double SLOW_LINEAR = 0.10;
    /**
     * Time without a scan after which motion is blocked.
     */
    public static final long SCAN_TIMEOUT_MS = 500;

    /**
     * A velocity request and what was actually sent after filtering.
     *
     * @param requestedLinear linear speed asked for, m/s
     * @param requestedAngular turn rate asked for, rad/s
     * @param sentLinear linear speed sent to the robot, m/s
     * @param sentAngular turn rate sent to the robot, rad/s
     * @param reason why the command was limited, empty if it was not
     */
    public record Command(double requestedLinear, double requestedAngular,
                          double sentLinear, double sentAngular, String reason) {
        /**
         * Placeholder before any command has been sent.
         */
        public static final Command NONE = new Command(0, 0, 0, 0, "");

        /**
         * @return true if the filter changed the command
         */
        public boolean limited() {
            return !reason.isEmpty();
        }
    }

    private final RobotIO inner;
    private final CollisionDetector detector;
    private final List<Consumer<Scan>> scanListeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "safety-watchdog");
        t.setDaemon(true);
        return t;
    });

    private volatile CollisionDetector.Status status = CollisionDetector.Status.UNKNOWN;
    private volatile Command lastCommand = Command.NONE;
    private volatile long lastScanNanos = System.nanoTime();
    private volatile boolean moving;

    /**
     * Wraps a robot and starts the stale-scan watchdog.
     *
     * @param inner robot to protect
     * @param detector detector fed with the inner robot's scans
     */
    public SafeRobotIO(RobotIO inner, CollisionDetector detector) {
        this.inner = inner;
        this.detector = detector;
        inner.addScanListener(scan -> {
            status = detector.update(scan);
            lastScanNanos = System.nanoTime();
            for (Consumer<Scan> listener : scanListeners) listener.accept(scan);
        });
        watchdog.scheduleAtFixedRate(this::checkStale, 100, 100, TimeUnit.MILLISECONDS);
    }

    @Override
    public void addScanListener(Consumer<Scan> listener) {
        scanListeners.add(listener);
    }

    /**
     * Filters the command against the latest collision status and forwards the result.
     */
    @Override
    public void setVelocity(double linear, double angular) {
        Command command = filter(linear, angular);
        lastCommand = command;
        moving = command.sentLinear() != 0.0 || command.sentAngular() != 0.0;
        inner.setVelocity(command.sentLinear(), command.sentAngular());
    }

    @Override
    public String describe() {
        return inner.describe() + " [safe]";
    }

    /**
     * Stops the watchdog and closes the wrapped robot.
     */
    @Override
    public void close() {
        watchdog.shutdownNow();
        inner.close();
    }

    /**
     * @return collision status from the latest scan
     */
    public CollisionDetector.Status status() {
        return status;
    }

    /**
     * @return the most recent command and how it was filtered
     */
    public Command lastCommand() {
        return lastCommand;
    }

    /**
     * @return true if no scan has arrived within {@link #SCAN_TIMEOUT_MS}
     */
    public boolean isStale() {
        return System.nanoTime() - lastScanNanos > TimeUnit.MILLISECONDS.toNanos(SCAN_TIMEOUT_MS);
    }

    /**
     * @return the detector in use
     */
    public CollisionDetector detector() {
        return detector;
    }

    /**
     * Applies the zone rules to one command.
     *
     * @param linear requested linear speed
     * @param angular requested turn rate
     * @return the filtered command with a reason
     */
    private Command filter(double linear, double angular) {
        if (isStale()) {
            return new Command(linear, angular, 0.0, 0.0,
                    linear != 0.0 || angular != 0.0 ? "no lidar" : "");
        }
        CollisionDetector.Status s = status;
        double v = linear;
        String reason = "";
        if (linear > 0.0) {
            CollisionDetector.Level front = s.level(CollisionDetector.Zone.FRONT);
            if (front == CollisionDetector.Level.STOP) {
                v = 0.0;
                reason = "front STOP";
            } else if (front == CollisionDetector.Level.SLOW && linear > SLOW_LINEAR) {
                v = SLOW_LINEAR;
                reason = "front SLOW";
            }
        } else if (linear < 0.0) {
            CollisionDetector.Level back = s.level(CollisionDetector.Zone.BACK);
            if (back == CollisionDetector.Level.STOP) {
                v = 0.0;
                reason = "back STOP";
            } else if (back == CollisionDetector.Level.SLOW && linear < -SLOW_LINEAR) {
                v = -SLOW_LINEAR;
                reason = "back SLOW";
            }
        }
        return new Command(linear, angular, v, angular, reason);
    }

    /**
     * Watchdog task: stops the robot once if it is moving and scans have gone stale.
     */
    private void checkStale() {
        try {
            if (moving && isStale()) {
                moving = false;
                lastCommand = new Command(lastCommand.requestedLinear(), lastCommand.requestedAngular(),
                        0.0, 0.0, "no lidar");
                inner.stop();
                System.err.println("Safety: no lidar for " + SCAN_TIMEOUT_MS + " ms, stopping.");
            }
        } catch (RuntimeException ex) {
            System.err.println("Safety watchdog failed: " + ex);
        }
    }
}

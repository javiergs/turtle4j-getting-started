package examples.robot;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class SafeRobotIO implements RobotIO {
    public static final double SLOW_LINEAR = 0.10;
    public static final long SCAN_TIMEOUT_MS = 500;

    public record Command(double requestedLinear, double requestedAngular,
                          double sentLinear, double sentAngular, String reason) {
        public static final Command NONE = new Command(0, 0, 0, 0, "");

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

    @Override
    public void close() {
        watchdog.shutdownNow();
        inner.close();
    }

    public CollisionDetector.Status status() {
        return status;
    }

    public Command lastCommand() {
        return lastCommand;
    }

    public boolean isStale() {
        return System.nanoTime() - lastScanNanos > TimeUnit.MILLISECONDS.toNanos(SCAN_TIMEOUT_MS);
    }

    public CollisionDetector detector() {
        return detector;
    }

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

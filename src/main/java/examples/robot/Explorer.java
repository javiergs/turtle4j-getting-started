package examples.robot;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class Explorer {
    public enum State { IDLE, PLANNING, FOLLOWING, DONE }

    private static final int TICK_MS = 100;
    private static final int MIN_FRONTIER = 8;
    private static final int MAX_PLAN_ATTEMPTS = 6;
    private static final double HARD_RADIUS = SimRobotIO.ROBOT_RADIUS + 0.10;
    private static final double SOFT_RADIUS = 0.55;
    private static final double IGNORE_NEAR_ROBOT = 0.45;
    private static final double BLACKLIST_RADIUS = 0.35;
    private static final double LOOKAHEAD = 0.35;
    private static final double GOAL_TOLERANCE = 0.25;
    private static final double TURN_IN_PLACE = Math.toRadians(35);
    private static final double ANGULAR_GAIN = 1.8;
    private static final long REPLAN_MS = 3000;
    private static final long BLOCKED_MS = 2000;
    private static final long NO_PROGRESS_MS = 12000;
    private static final int EMPTY_PLANS_TO_FINISH = 3;

    private final RobotIO driver;
    private final SlamMapper mapper;
    private final OccupancyGrid grid;
    private final double maxLinear;
    private final double maxAngular;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "explorer");
        t.setDaemon(true);
        return t;
    });
    private final List<Point2D.Double> blacklist = new ArrayList<>();

    private volatile State state = State.IDLE;
    private volatile List<Point2D.Double> path = List.of();
    private volatile List<FrontierFinder.Frontier> frontiers = List.of();
    private volatile Point2D.Double target;
    private volatile String note = "";
    private ScheduledFuture<?> task;
    private long plannedAt;
    private long blockedSince;
    private long progressAt;
    private double bestDistance;
    private int emptyPlans;
    private long startedAt;
    private long finishedAt;

    public Explorer(RobotIO driver, SlamMapper mapper, OccupancyGrid grid, double maxLinear, double maxAngular) {
        this.driver = driver;
        this.mapper = mapper;
        this.grid = grid;
        this.maxLinear = maxLinear;
        this.maxAngular = maxAngular;
    }

    public synchronized void start() {
        if (task != null) return;
        blacklist.clear();
        emptyPlans = 0;
        path = List.of();
        target = null;
        startedAt = System.currentTimeMillis();
        finishedAt = 0;
        state = State.PLANNING;
        note = "starting";
        task = scheduler.scheduleAtFixedRate(this::tick, 0, TICK_MS, TimeUnit.MILLISECONDS);
    }

    public synchronized void stop() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
        if (state != State.DONE) state = State.IDLE;
        path = List.of();
        driver.stop();
    }

    public synchronized boolean running() {
        return task != null;
    }

    public void close() {
        stop();
        scheduler.shutdownNow();
    }

    public State state() {
        return state;
    }

    public List<Point2D.Double> path() {
        return path;
    }

    public List<FrontierFinder.Frontier> frontiers() {
        return frontiers;
    }

    public Point2D.Double target() {
        return target;
    }

    public String status() {
        long end = finishedAt > 0 ? finishedAt : System.currentTimeMillis();
        String time = startedAt > 0 ? String.format("  %.0fs", (end - startedAt) / 1000.0) : "";
        return "explore " + state + time + "  frontiers=" + frontiers.size() + (note.isEmpty() ? "" : "  " + note);
    }

    private void tick() {
        try {
            RobotIO.Pose pose = mapper.mapPose();
            if (pose == null) return;
            long now = System.currentTimeMillis();
            boolean needPlan = path.isEmpty() || now - plannedAt > REPLAN_MS;
            if (needPlan && !plan(pose, now)) return;
            follow(pose, now);
        } catch (RuntimeException ex) {
            note = "error: " + ex.getMessage();
            driver.stop();
        }
    }

    private boolean plan(RobotIO.Pose pose, long now) {
        state = State.PLANNING;
        float[] cells = grid.snapshot();
        List<FrontierFinder.Frontier> found = new ArrayList<>();
        for (FrontierFinder.Frontier f : FrontierFinder.find(grid, cells, MIN_FRONTIER)) {
            if (Math.hypot(f.x() - pose.x(), f.y() - pose.y()) < IGNORE_NEAR_ROBOT) continue;
            if (blacklisted(f.x(), f.y())) continue;
            found.add(f);
        }
        found.sort(Comparator.comparingDouble(f ->
                Math.hypot(f.x() - pose.x(), f.y() - pose.y()) - 0.02 * Math.min(f.size(), 60)));
        frontiers = List.copyOf(found);

        if (found.isEmpty()) {
            if (++emptyPlans >= EMPTY_PLANS_TO_FINISH) finish("no frontiers left");
            else driver.setVelocity(0.0, maxAngular * 0.6);
            return false;
        }
        emptyPlans = 0;

        PathPlanner planner = new PathPlanner(grid, cells, HARD_RADIUS, SOFT_RADIUS);
        Point2D.Double previous = target;
        for (int i = 0; i < Math.min(MAX_PLAN_ATTEMPTS, found.size()); i++) {
            FrontierFinder.Frontier f = found.get(i);
            List<Point2D.Double> candidate = planner.plan(pose.x(), pose.y(), f.x(), f.y());
            if (candidate.size() >= 2) {
                path = List.copyOf(candidate);
                target = new Point2D.Double(f.x(), f.y());
                plannedAt = now;
                if (previous == null || previous.distance(target) > BLACKLIST_RADIUS) {
                    progressAt = now;
                    bestDistance = Double.MAX_VALUE;
                }
                state = State.FOLLOWING;
                note = String.format("target (%.1f, %.1f)", f.x(), f.y());
                return true;
            }
            blacklist.add(new Point2D.Double(f.x(), f.y()));
        }
        path = List.of();
        note = "no path to frontiers";
        driver.stop();
        return false;
    }

    private void follow(RobotIO.Pose pose, long now) {
        List<Point2D.Double> p = path;
        Point2D.Double goal = p.get(p.size() - 1);
        double toGoal = Math.hypot(goal.x - pose.x(), goal.y - pose.y());
        if (toGoal < GOAL_TOLERANCE) {
            path = List.of();
            driver.stop();
            return;
        }

        if (toGoal < bestDistance - 0.05) {
            bestDistance = toGoal;
            progressAt = now;
        } else if (now - progressAt > NO_PROGRESS_MS) {
            abandon("no progress");
            return;
        }

        Point2D.Double look = lookahead(p, pose);
        double heading = Math.atan2(look.y - pose.y(), look.x - pose.x());
        double error = Math.atan2(Math.sin(heading - pose.theta()), Math.cos(heading - pose.theta()));
        double w = Math.max(-maxAngular, Math.min(maxAngular, ANGULAR_GAIN * error));
        double v = Math.abs(error) > TURN_IN_PLACE ? 0.0 : maxLinear * Math.cos(error);
        driver.setVelocity(v, w);

        if (driver instanceof SafeRobotIO safe && safe.lastCommand().reason().startsWith("front STOP") && v > 0) {
            if (blockedSince == 0) blockedSince = now;
            else if (now - blockedSince > BLOCKED_MS) abandon("blocked");
        } else {
            blockedSince = 0;
        }
    }

    private Point2D.Double lookahead(List<Point2D.Double> p, RobotIO.Pose pose) {
        int nearest = 0;
        double nearestDist = Double.MAX_VALUE;
        for (int i = 0; i < p.size(); i++) {
            double d = Math.hypot(p.get(i).x - pose.x(), p.get(i).y - pose.y());
            if (d < nearestDist) {
                nearestDist = d;
                nearest = i;
            }
        }
        for (int i = nearest; i < p.size(); i++) {
            if (Math.hypot(p.get(i).x - pose.x(), p.get(i).y - pose.y()) >= LOOKAHEAD) return p.get(i);
        }
        return p.get(p.size() - 1);
    }

    private void abandon(String reason) {
        if (target != null) blacklist.add(target);
        note = reason + ", trying another frontier";
        path = List.of();
        blockedSince = 0;
        driver.setVelocity(-maxLinear * 0.5, 0.0);
    }

    private void finish(String reason) {
        state = State.DONE;
        note = reason;
        finishedAt = System.currentTimeMillis();
        path = List.of();
        target = null;
        driver.stop();
        synchronized (this) {
            if (task != null) {
                task.cancel(false);
                task = null;
            }
        }
    }

    private boolean blacklisted(double x, double y) {
        for (Point2D.Double b : blacklist) {
            if (b.distance(x, y) < BLACKLIST_RADIUS) return true;
        }
        return false;
    }
}

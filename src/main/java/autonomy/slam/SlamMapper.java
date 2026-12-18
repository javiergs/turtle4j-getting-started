package autonomy.slam;

import autonomy.io.RobotIO;
import autonomy.sim.SimRobotIO;
/**
 * Incremental scan-matching mapper (SLAM without loop closure).
 * <p>
 * It keeps a correction transform from the odometry frame to the map frame. For each scan it
 * predicts
 * the map pose as {@code correction * odom}, refines it with a {@link ScanMatcher}, updates the
 * correction from accepted matches, and integrates the scan into the {@link OccupancyGrid} at the
 * refined pose. The first 5 scans build an initial map without matching, and matching is skipped
 * while
 * the robot is stationary to avoid creep. With matching disabled it is plain mapping from
 * odometry.
 */
public final class SlamMapper {
    private static final int WARMUP_SCANS = 5;
    private static final double MIN_MOVE = 0.002;
    private static final double MIN_TURN = Math.toRadians(0.2);

    private final OccupancyGrid grid;
    private final ScanMatcher matcher;
    private final boolean matching;
    private final double lidarOffsetRad;

    private RobotIO.Pose odom;
    private RobotIO.Pose correction = new RobotIO.Pose(0L, 0.0, 0.0, 0.0);
    private RobotIO.Pose lastMatchedOdom;
    private volatile RobotIO.Pose mapPose;
    private volatile ScanMatcher.Result lastResult;
    private long matched;
    private long rejected;

    /**
     * @param grid map to build
     * @param lidarOffsetRad rotation from lidar angle 0 to robot forward, in radians
     * @param matching false to trust odometry and skip scan matching
     */
    public SlamMapper(OccupancyGrid grid, double lidarOffsetRad, boolean matching) {
        this.grid = grid;
        this.lidarOffsetRad = lidarOffsetRad;
        this.matching = matching;
        this.matcher = new ScanMatcher(lidarOffsetRad, SimRobotIO.ROBOT_RADIUS, 2);
    }

    /**
     * Feeds the latest odometry pose and updates {@link #mapPose()} with the current correction.
     *
     * @param odomPose pose in the odometry frame
     */
    public synchronized void onPose(RobotIO.Pose odomPose) {
        odom = odomPose;
        mapPose = compose(correction, odomPose);
    }

    /**
     * Matches a scan (when enabled and the robot has moved) and adds it to the map. Ignored until
     * the first
     * pose has arrived.
     *
     * @param scan the scan
     */
    public synchronized void onScan(RobotIO.Scan scan) {
        if (odom == null) return;
        RobotIO.Pose guess = compose(correction, odom);
        RobotIO.Pose used = guess;
        boolean moved = lastMatchedOdom == null
                || odom.distanceTo(lastMatchedOdom) > MIN_MOVE
                || Math.abs(angleDiff(odom.theta(), lastMatchedOdom.theta())) > MIN_TURN;
        if (matching && moved && grid.scansIntegrated() >= WARMUP_SCANS) {
            ScanMatcher.Result result = matcher.match(grid, scan, guess);
            lastResult = result;
            if (result.accepted()) {
                used = result.pose();
                correction = compose(used, inverse(odom));
                matched++;
            } else {
                rejected++;
            }
            lastMatchedOdom = odom;
        }
        grid.integrate(scan, used, lidarOffsetRad);
        mapPose = used;
    }

    /**
     * @return best estimate of the robot pose in the map frame, or null before the first pose
     */
    public RobotIO.Pose mapPose() {
        return mapPose;
    }

    /**
     * @return result of the most recent match attempt, or null
     */
    public ScanMatcher.Result lastResult() {
        return lastResult;
    }

    /**
     * @return number of accepted matches since the last reset
     */
    public synchronized long matched() {
        return matched;
    }

    /**
     * @return number of rejected matches since the last reset
     */
    public synchronized long rejected() {
        return rejected;
    }

    /**
     * @return true if scan matching is enabled
     */
    public boolean matching() {
        return matching;
    }

    /**
     * Clears the map, the correction and the match counters.
     */
    public synchronized void reset() {
        grid.clear();
        correction = new RobotIO.Pose(0L, 0.0, 0.0, 0.0);
        lastMatchedOdom = null;
        matched = 0;
        rejected = 0;
        if (odom != null) mapPose = odom;
    }

    /**
     * Composes two rigid 2D transforms: applies {@code b} in the frame of {@code a}.
     *
     * @param a outer transform
     * @param b inner transform
     * @return {@code a * b}, carrying the timestamp of {@code b}
     */
    public static RobotIO.Pose compose(RobotIO.Pose a, RobotIO.Pose b) {
        double c = Math.cos(a.theta());
        double s = Math.sin(a.theta());
        return new RobotIO.Pose(b.stampMillis(),
                a.x() + c * b.x() - s * b.y(),
                a.y() + s * b.x() + c * b.y(),
                Math.atan2(Math.sin(a.theta() + b.theta()), Math.cos(a.theta() + b.theta())));
    }

    /**
     * Inverts a rigid 2D transform, so that {@code compose(p, inverse(p))} is the identity.
     *
     * @param p transform to invert
     * @return the inverse
     */
    public static RobotIO.Pose inverse(RobotIO.Pose p) {
        double c = Math.cos(p.theta());
        double s = Math.sin(p.theta());
        return new RobotIO.Pose(p.stampMillis(), -(c * p.x() + s * p.y()), -(-s * p.x() + c * p.y()), -p.theta());
    }

    /**
     * Returns {@code a - b} wrapped to [-pi, pi].
     */
    private static double angleDiff(double a, double b) {
        return Math.atan2(Math.sin(a - b), Math.cos(a - b));
    }
}

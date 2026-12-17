package examples.robot;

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

    public SlamMapper(OccupancyGrid grid, double lidarOffsetRad, boolean matching) {
        this.grid = grid;
        this.lidarOffsetRad = lidarOffsetRad;
        this.matching = matching;
        this.matcher = new ScanMatcher(lidarOffsetRad, SimRobotIO.SELF_FILTER_RANGE, 2);
    }

    public synchronized void onPose(RobotIO.Pose odomPose) {
        odom = odomPose;
        mapPose = compose(correction, odomPose);
    }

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

    public RobotIO.Pose mapPose() {
        return mapPose;
    }

    public ScanMatcher.Result lastResult() {
        return lastResult;
    }

    public synchronized long matched() {
        return matched;
    }

    public synchronized long rejected() {
        return rejected;
    }

    public boolean matching() {
        return matching;
    }

    public synchronized void reset() {
        grid.clear();
        correction = new RobotIO.Pose(0L, 0.0, 0.0, 0.0);
        lastMatchedOdom = null;
        matched = 0;
        rejected = 0;
        if (odom != null) mapPose = odom;
    }

    public static RobotIO.Pose compose(RobotIO.Pose a, RobotIO.Pose b) {
        double c = Math.cos(a.theta());
        double s = Math.sin(a.theta());
        return new RobotIO.Pose(b.stampMillis(),
                a.x() + c * b.x() - s * b.y(),
                a.y() + s * b.x() + c * b.y(),
                Math.atan2(Math.sin(a.theta() + b.theta()), Math.cos(a.theta() + b.theta())));
    }

    public static RobotIO.Pose inverse(RobotIO.Pose p) {
        double c = Math.cos(p.theta());
        double s = Math.sin(p.theta());
        return new RobotIO.Pose(p.stampMillis(), -(c * p.x() + s * p.y()), -(-s * p.x() + c * p.y()), -p.theta());
    }

    private static double angleDiff(double a, double b) {
        return Math.atan2(Math.sin(a - b), Math.cos(a - b));
    }
}

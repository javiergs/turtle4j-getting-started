package autonomy.slam;

import autonomy.io.RobotIO;
/**
 * Aligns a scan against an occupancy grid to correct an odometry pose guess.
 * <p>
 * Scan endpoints are scored by how well they land on occupied cells of a slightly blurred copy of
 * the
 * map, sampled bilinearly. Starting at the guess, a hill climb tries steps in x, y and heading and
 * keeps any improvement; step sizes start at 10 cm and 4 degrees and are halved four times. A
 * result
 * that moves more than 25 cm or 10 degrees from the guess, or a scan with fewer than 40 usable
 * beams,
 * is rejected.
 */
public final class ScanMatcher {
    private static final double START_LINEAR = 0.10;
    private static final double START_ANGULAR = Math.toRadians(4.0);
    private static final int LEVELS = 4;
    private static final int MAX_ITERATIONS = 25;
    private static final float NEIGHBOR_WEIGHT = 0.6f;
    private static final double MAX_JUMP = 0.25;
    private static final double MAX_TURN = Math.toRadians(10.0);
    private static final int MIN_BEAMS = 40;

    /**
     * Outcome of {@link #match(OccupancyGrid, RobotIO.Scan, RobotIO.Pose)}.
     *
     * @param pose matched pose if accepted, otherwise the guess
     * @param score map score of the best pose found
     * @param guessScore map score of the guess
     * @param beams number of beams used
     * @param accepted true if the correction passed the sanity limits
     */
    public record Result(RobotIO.Pose pose, double score, double guessScore, int beams, boolean accepted) { }

    private final double lidarOffsetRad;
    private final double ignoreBelow;
    private final int beamStride;

    /**
     * @param lidarOffsetRad rotation from lidar angle 0 to robot forward, in radians
     * @param ignoreBelow beams shorter than this, in meters, are skipped
     * @param beamStride use every n-th beam, at least 1
     */
    public ScanMatcher(double lidarOffsetRad, double ignoreBelow, int beamStride) {
        this.lidarOffsetRad = lidarOffsetRad;
        this.ignoreBelow = ignoreBelow;
        this.beamStride = Math.max(1, beamStride);
    }

    /**
     * Finds the pose near {@code guess} where the scan best fits the map.
     *
     * @param grid map built so far
     * @param scan the new scan
     * @param guess predicted robot pose in map coordinates
     * @return the match result
     */
    public Result match(OccupancyGrid grid, RobotIO.Scan scan, RobotIO.Pose guess) {
        double[] lx = new double[scan.ranges().length];
        double[] ly = new double[lx.length];
        int n = 0;
        for (int i = 0; i < scan.ranges().length; i += beamStride) {
            double r = scan.ranges()[i];
            if (!scan.isValid(i) || r < ignoreBelow) continue;
            double a = scan.angle(i) + lidarOffsetRad;
            lx[n] = r * Math.cos(a);
            ly[n] = r * Math.sin(a);
            n++;
        }
        if (n < MIN_BEAMS) return new Result(guess, 0, 0, n, false);

        Field field = new Field(grid);
        double guessScore = field.score(lx, ly, n, guess.x(), guess.y(), guess.theta());
        double bx = guess.x();
        double by = guess.y();
        double bt = guess.theta();
        double best = guessScore;
        double linear = START_LINEAR;
        double angular = START_ANGULAR;

        for (int level = 0; level < LEVELS; level++) {
            for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
                double[][] candidates = {
                        {bx + linear, by, bt}, {bx - linear, by, bt},
                        {bx, by + linear, bt}, {bx, by - linear, bt},
                        {bx, by, bt + angular}, {bx, by, bt - angular}};
                double[] winner = null;
                for (double[] c : candidates) {
                    double s = field.score(lx, ly, n, c[0], c[1], c[2]);
                    if (s > best) {
                        best = s;
                        winner = c;
                    }
                }
                if (winner == null) break;
                bx = winner[0];
                by = winner[1];
                bt = winner[2];
            }
            linear /= 2.0;
            angular /= 2.0;
        }

        RobotIO.Pose result = new RobotIO.Pose(guess.stampMillis(), bx, by, Math.atan2(Math.sin(bt), Math.cos(bt)));
        double turn = Math.abs(Math.atan2(Math.sin(bt - guess.theta()), Math.cos(bt - guess.theta())));
        boolean accepted = result.distanceTo(guess) <= MAX_JUMP && turn <= MAX_TURN;
        return new Result(accepted ? result : guess, best, guessScore, n, accepted);
    }

    /**
     * Immutable scoring copy of the map: occupancy scaled to [0, 1] and spread to neighboring
     * cells, which
     * widens the basin the hill climb can converge from.
     */
    private static final class Field {
        private final float[] values;
        private final int width;
        private final int height;
        private final double originX;
        private final double originY;
        private final double resolution;

        Field(OccupancyGrid grid) {
            float[] logOdds = grid.snapshot();
            width = grid.width();
            height = grid.height();
            originX = grid.originX();
            originY = grid.originY();
            resolution = grid.resolution();
            float[] occupancy = new float[logOdds.length];
            for (int i = 0; i < logOdds.length; i++) occupancy[i] = Math.max(0f, logOdds[i]) / 4f;
            values = new float[logOdds.length];
            for (int y = 1; y < height - 1; y++) {
                for (int x = 1; x < width - 1; x++) {
                    int i = y * width + x;
                    float v = occupancy[i];
                    if (v == 0f && !hasOccupiedNeighbor(occupancy, i)) continue;
                    float neighbors = 0f;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if (dx != 0 || dy != 0) neighbors = Math.max(neighbors, occupancy[i + dy * width + dx]);
                        }
                    }
                    values[i] = Math.max(v, neighbors * NEIGHBOR_WEIGHT);
                }
            }
        }

        /**
         * Tells whether any of the 8 neighbors of cell {@code i} is occupied.
         */
        private boolean hasOccupiedNeighbor(float[] occupancy, int i) {
            return occupancy[i - 1] > 0 || occupancy[i + 1] > 0
                    || occupancy[i - width] > 0 || occupancy[i + width] > 0
                    || occupancy[i - width - 1] > 0 || occupancy[i - width + 1] > 0
                    || occupancy[i + width - 1] > 0 || occupancy[i + width + 1] > 0;
        }

        /**
         * Sums the field value under every scan point transformed by a candidate pose.
         *
         * @param lx point x coordinates in the robot frame
         * @param ly point y coordinates in the robot frame
         * @param n number of points
         * @param x candidate x
         * @param y candidate y
         * @param theta candidate heading
         * @return total score, higher is better
         */
        double score(double[] lx, double[] ly, int n, double x, double y, double theta) {
            double c = Math.cos(theta);
            double s = Math.sin(theta);
            double total = 0;
            for (int i = 0; i < n; i++) {
                total += sample(x + c * lx[i] - s * ly[i], y + s * lx[i] + c * ly[i]);
            }
            return total;
        }

        /**
         * Bilinearly interpolates the field at a world position; 0 outside the map.
         */
        private double sample(double wx, double wy) {
            double gx = (wx - originX) / resolution - 0.5;
            double gy = (wy - originY) / resolution - 0.5;
            int x0 = (int) Math.floor(gx);
            int y0 = (int) Math.floor(gy);
            if (x0 < 0 || y0 < 0 || x0 + 1 >= width || y0 + 1 >= height) return 0;
            double fx = gx - x0;
            double fy = gy - y0;
            int i = y0 * width + x0;
            double top = values[i] * (1 - fx) + values[i + 1] * fx;
            double bottom = values[i + width] * (1 - fx) + values[i + width + 1] * fx;
            return top * (1 - fy) + bottom * fy;
        }
    }
}

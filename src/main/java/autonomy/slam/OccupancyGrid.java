package autonomy.slam;

import autonomy.io.RobotIO;
import java.util.Arrays;

/**
 * Square log-odds occupancy grid centered on the origin.
 * <p>
 * Each scan beam is traced from the robot to its endpoint with Bresenham's line algorithm: cells
 * along
 * the beam become more likely free (-0.40), the endpoint cell more likely occupied (+0.85), and
 * values
 * are clamped to [-4, 4]. Zero means unknown. All public methods that touch cell values are
 * thread-safe.
 */
public final class OccupancyGrid {
    private static final float LOG_ODDS_HIT = 0.85f;
    private static final float LOG_ODDS_MISS = -0.40f;
    private static final float LOG_ODDS_MIN = -4.0f;
    private static final float LOG_ODDS_MAX = 4.0f;

    private final double resolution;
    private final int width;
    private final int height;
    private final double originX;
    private final double originY;
    private final double ignoreBelow;
    private final float[] logOdds;
    private long scansIntegrated;

    /**
     * Creates an empty (all unknown) grid.
     *
     * @param resolution cell size in meters
     * @param sizeMeters side length of the square map in meters
     * @param ignoreBelow beams shorter than this, in meters, are skipped as self-hits
     */
    public OccupancyGrid(double resolution, double sizeMeters, double ignoreBelow) {
        this.resolution = resolution;
        this.width = (int) Math.ceil(sizeMeters / resolution);
        this.height = width;
        this.originX = -sizeMeters / 2.0;
        this.originY = -sizeMeters / 2.0;
        this.ignoreBelow = ignoreBelow;
        this.logOdds = new float[width * height];
    }

    /**
     * Adds one scan taken at a known pose.
     *
     * @param scan the scan
     * @param pose robot pose in map coordinates when the scan was taken
     * @param lidarOffsetRad rotation from lidar angle 0 to robot forward, in radians
     */
    public synchronized void integrate(RobotIO.Scan scan, RobotIO.Pose pose, double lidarOffsetRad) {
        int x0 = cellX(pose.x());
        int y0 = cellY(pose.y());
        double[] ranges = scan.ranges();
        for (int i = 0; i < ranges.length; i++) {
            if (!scan.isValid(i) || ranges[i] < ignoreBelow) continue;
            double a = pose.theta() + scan.angle(i) + lidarOffsetRad;
            int x1 = cellX(pose.x() + ranges[i] * Math.cos(a));
            int y1 = cellY(pose.y() + ranges[i] * Math.sin(a));
            trace(x0, y0, x1, y1);
        }
        scansIntegrated++;
    }

    /**
     * Marks the cells from (x0, y0) to (x1, y1) as free and the last one as occupied.
     */
    private void trace(int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        int x = x0;
        int y = y0;
        while (x != x1 || y != y1) {
            add(x, y, LOG_ODDS_MISS);
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y += sy;
            }
        }
        add(x1, y1, LOG_ODDS_HIT);
    }

    /**
     * Adds a log-odds delta to one cell, clamped; cells outside the grid are ignored.
     */
    private void add(int cx, int cy, float delta) {
        if (cx < 0 || cy < 0 || cx >= width || cy >= height) return;
        int index = cy * width + cx;
        logOdds[index] = Math.max(LOG_ODDS_MIN, Math.min(LOG_ODDS_MAX, logOdds[index] + delta));
    }

    /**
     * @return a copy of all log-odds values, row-major with index {@code cy * width + cx}
     */
    public synchronized float[] snapshot() {
        return logOdds.clone();
    }

    /**
     * @param cx cell column
     * @param cy cell row
     * @return occupancy probability of the cell, 0.5 outside the grid
     */
    public synchronized double probability(int cx, int cy) {
        if (cx < 0 || cy < 0 || cx >= width || cy >= height) return 0.5;
        return 1.0 - 1.0 / (1.0 + Math.exp(logOdds[cy * width + cx]));
    }

    /**
     * @return number of scans added since creation or the last {@link #clear()}
     */
    public synchronized long scansIntegrated() {
        return scansIntegrated;
    }

    /**
     * Resets every cell to unknown and the scan count to zero.
     */
    public synchronized void clear() {
        Arrays.fill(logOdds, 0f);
        scansIntegrated = 0;
    }

    /**
     * @param x world x in meters
     * @return column of the cell containing {@code x}, possibly outside the grid
     */
    public int cellX(double x) {
        return (int) Math.floor((x - originX) / resolution);
    }

    /**
     * @param y world y in meters
     * @return row of the cell containing {@code y}, possibly outside the grid
     */
    public int cellY(double y) {
        return (int) Math.floor((y - originY) / resolution);
    }

    /**
     * @param cx cell column
     * @return world x of the cell center in meters
     */
    public double worldX(int cx) {
        return originX + (cx + 0.5) * resolution;
    }

    /**
     * @param cy cell row
     * @return world y of the cell center in meters
     */
    public double worldY(int cy) {
        return originY + (cy + 0.5) * resolution;
    }

    /**
     * @return cell size in meters
     */
    public double resolution() {
        return resolution;
    }

    /**
     * @return number of columns
     */
    public int width() {
        return width;
    }

    /**
     * @return number of rows
     */
    public int height() {
        return height;
    }

    /**
     * @return world x of the grid's left edge in meters
     */
    public double originX() {
        return originX;
    }

    /**
     * @return world y of the grid's bottom edge in meters
     */
    public double originY() {
        return originY;
    }
}

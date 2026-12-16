package examples.robot;

import java.util.Arrays;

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

    public OccupancyGrid(double resolution, double sizeMeters, double ignoreBelow) {
        this.resolution = resolution;
        this.width = (int) Math.ceil(sizeMeters / resolution);
        this.height = width;
        this.originX = -sizeMeters / 2.0;
        this.originY = -sizeMeters / 2.0;
        this.ignoreBelow = ignoreBelow;
        this.logOdds = new float[width * height];
    }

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

    private void add(int cx, int cy, float delta) {
        if (cx < 0 || cy < 0 || cx >= width || cy >= height) return;
        int index = cy * width + cx;
        logOdds[index] = Math.max(LOG_ODDS_MIN, Math.min(LOG_ODDS_MAX, logOdds[index] + delta));
    }

    public synchronized float[] snapshot() {
        return logOdds.clone();
    }

    public synchronized double probability(int cx, int cy) {
        if (cx < 0 || cy < 0 || cx >= width || cy >= height) return 0.5;
        return 1.0 - 1.0 / (1.0 + Math.exp(logOdds[cy * width + cx]));
    }

    public synchronized long scansIntegrated() {
        return scansIntegrated;
    }

    public synchronized void clear() {
        Arrays.fill(logOdds, 0f);
        scansIntegrated = 0;
    }

    public int cellX(double x) {
        return (int) Math.floor((x - originX) / resolution);
    }

    public int cellY(double y) {
        return (int) Math.floor((y - originY) / resolution);
    }

    public double worldX(int cx) {
        return originX + (cx + 0.5) * resolution;
    }

    public double worldY(int cy) {
        return originY + (cy + 0.5) * resolution;
    }

    public double resolution() {
        return resolution;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public double originX() {
        return originX;
    }

    public double originY() {
        return originY;
    }
}

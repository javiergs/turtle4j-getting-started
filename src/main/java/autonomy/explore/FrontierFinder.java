package autonomy.explore;

import autonomy.slam.OccupancyGrid;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds exploration frontiers in an occupancy grid, and defines the free / occupied / unknown
 * thresholds used by exploration and planning.
 * <p>
 * A frontier cell is a free cell with an unknown 4-neighbor. Frontier cells are grouped into
 * 8-connected clusters, small clusters are dropped, and each cluster is represented by its member
 * cell
 * closest to the cluster centroid, which is guaranteed to be a known-free cell.
 */
public final class FrontierFinder {
    /**
     * Log-odds below which a cell counts as free.
     */
    public static final float FREE_BELOW = -0.5f;
    /**
     * Log-odds above which a cell counts as occupied.
     */
    public static final float OCCUPIED_ABOVE = 0.5f;

    /**
     * One frontier cluster.
     *
     * @param x world x of the representative cell in meters
     * @param y world y of the representative cell in meters
     * @param size number of cells in the cluster
     */
    public record Frontier(double x, double y, int size) { }

    private FrontierFinder() { }

    /**
     * @param logOdds cell value
     * @return true if the cell is free
     */
    public static boolean isFree(float logOdds) {
        return logOdds < FREE_BELOW;
    }

    /**
     * @param logOdds cell value
     * @return true if the cell is occupied
     */
    public static boolean isOccupied(float logOdds) {
        return logOdds > OCCUPIED_ABOVE;
    }

    /**
     * @param logOdds cell value
     * @return true if the cell is neither free nor occupied
     */
    public static boolean isUnknown(float logOdds) {
        return !isFree(logOdds) && !isOccupied(logOdds);
    }

    /**
     * Finds all frontier clusters.
     *
     * @param grid grid that defines the geometry
     * @param cells a {@link OccupancyGrid#snapshot()} of that grid
     * @param minSize smallest cluster size to keep, in cells
     * @return clusters in no particular order
     */
    public static List<Frontier> find(OccupancyGrid grid, float[] cells, int minSize) {
        int w = grid.width();
        int h = grid.height();
        boolean[] frontier = new boolean[cells.length];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                if (!isFree(cells[i])) continue;
                if (isUnknown(cells[i - 1]) || isUnknown(cells[i + 1])
                        || isUnknown(cells[i - w]) || isUnknown(cells[i + w])) {
                    frontier[i] = true;
                }
            }
        }

        List<Frontier> result = new ArrayList<>();
        boolean[] seen = new boolean[cells.length];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        List<Integer> cluster = new ArrayList<>();
        for (int start = 0; start < cells.length; start++) {
            if (!frontier[start] || seen[start]) continue;
            cluster.clear();
            seen[start] = true;
            queue.add(start);
            while (!queue.isEmpty()) {
                int i = queue.poll();
                cluster.add(i);
                int cx = i % w;
                int cy = i / w;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = cx + dx;
                        int ny = cy + dy;
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                        int n = ny * w + nx;
                        if (frontier[n] && !seen[n]) {
                            seen[n] = true;
                            queue.add(n);
                        }
                    }
                }
            }
            if (cluster.size() < minSize) continue;

            double sx = 0;
            double sy = 0;
            for (int i : cluster) {
                sx += i % w;
                sy += i / w;
            }
            sx /= cluster.size();
            sy /= cluster.size();
            int best = cluster.get(0);
            double bestDist = Double.MAX_VALUE;
            for (int i : cluster) {
                double d = Math.hypot(i % w - sx, i / w - sy);
                if (d < bestDist) {
                    bestDist = d;
                    best = i;
                }
            }
            result.add(new Frontier(grid.worldX(best % w), grid.worldY(best / w), cluster.size()));
        }
        return result;
    }
}

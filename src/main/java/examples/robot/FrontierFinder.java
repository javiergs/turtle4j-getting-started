package examples.robot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class FrontierFinder {
    public static final float FREE_BELOW = -0.5f;
    public static final float OCCUPIED_ABOVE = 0.5f;

    public record Frontier(double x, double y, int size) { }

    private FrontierFinder() { }

    public static boolean isFree(float logOdds) {
        return logOdds < FREE_BELOW;
    }

    public static boolean isOccupied(float logOdds) {
        return logOdds > OCCUPIED_ABOVE;
    }

    public static boolean isUnknown(float logOdds) {
        return !isFree(logOdds) && !isOccupied(logOdds);
    }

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

package examples.robot;

import java.awt.geom.Point2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

public final class PathPlanner {
    private static final double SQRT2 = Math.sqrt(2.0);
    private static final double SOFT_PENALTY = 4.0;
    private static final int GOAL_SEARCH_CELLS = 12;
    private static final int START_CLEAR_CELLS = 6;

    private final OccupancyGrid grid;
    private final float[] cells;
    private final int width;
    private final int height;
    private final int hardCells;
    private final int softCells;
    private final int[] obstacleDistance;

    public PathPlanner(OccupancyGrid grid, float[] cells, double hardRadius, double softRadius) {
        this.grid = grid;
        this.cells = cells;
        this.width = grid.width();
        this.height = grid.height();
        this.hardCells = (int) Math.ceil(hardRadius / grid.resolution());
        this.softCells = (int) Math.ceil(softRadius / grid.resolution());
        this.obstacleDistance = distanceToObstacles(softCells + 1);
    }

    public List<Point2D.Double> plan(double sx, double sy, double gx, double gy) {
        int start = index(grid.cellX(sx), grid.cellY(sy));
        int goal = index(grid.cellX(gx), grid.cellY(gy));
        if (start < 0 || goal < 0) return List.of();
        goal = nearestTraversable(goal);
        if (goal < 0) return List.of();

        double[] cost = new double[cells.length];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        int[] parent = new int[cells.length];
        Arrays.fill(parent, -1);
        boolean[] closed = new boolean[cells.length];
        int goalX = goal % width;
        int goalY = goal / width;
        PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
        cost[start] = 0;
        open.add(new double[] {heuristic(start, goalX, goalY), start});

        while (!open.isEmpty()) {
            int current = (int) open.poll()[1];
            if (closed[current]) continue;
            if (current == goal) return smooth(reconstruct(parent, goal));
            closed[current] = true;
            int cx = current % width;
            int cy = current / width;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int nx = cx + dx;
                    int ny = cy + dy;
                    if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                    int next = ny * width + nx;
                    boolean nearStart = Math.max(Math.abs(nx - start % width), Math.abs(ny - start / width)) <= START_CLEAR_CELLS
                            && !FrontierFinder.isOccupied(cells[next]) && obstacleDistance[next] > hardCells / 2;
                    if (closed[next] || (!traversable(next) && !nearStart && next != goal)) continue;
                    double step = (dx != 0 && dy != 0 ? SQRT2 : 1.0) + penalty(next);
                    double candidate = cost[current] + step;
                    if (candidate < cost[next]) {
                        cost[next] = candidate;
                        parent[next] = current;
                        open.add(new double[] {candidate + heuristic(next, goalX, goalY), next});
                    }
                }
            }
        }
        return List.of();
    }

    public boolean traversable(int i) {
        return FrontierFinder.isFree(cells[i]) && obstacleDistance[i] > hardCells;
    }

    private double penalty(int i) {
        int d = obstacleDistance[i];
        if (d > softCells) return 0;
        return SOFT_PENALTY * (softCells - d + 1) / (double) (softCells - hardCells + 1);
    }

    private double heuristic(int i, int goalX, int goalY) {
        int dx = Math.abs(i % width - goalX);
        int dy = Math.abs(i / width - goalY);
        return Math.max(dx, dy) + (SQRT2 - 1) * Math.min(dx, dy);
    }

    private int nearestTraversable(int goal) {
        if (traversable(goal)) return goal;
        int gx = goal % width;
        int gy = goal / width;
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int dy = -GOAL_SEARCH_CELLS; dy <= GOAL_SEARCH_CELLS; dy++) {
            for (int dx = -GOAL_SEARCH_CELLS; dx <= GOAL_SEARCH_CELLS; dx++) {
                int i = index(gx + dx, gy + dy);
                if (i < 0 || !traversable(i)) continue;
                double d = Math.hypot(dx, dy);
                if (d < bestDist) {
                    bestDist = d;
                    best = i;
                }
            }
        }
        return best;
    }

    private List<Integer> reconstruct(int[] parent, int goal) {
        List<Integer> path = new ArrayList<>();
        for (int i = goal; i >= 0; i = parent[i]) path.add(i);
        Collections.reverse(path);
        return path;
    }

    private List<Point2D.Double> smooth(List<Integer> path) {
        List<Point2D.Double> out = new ArrayList<>();
        if (path.isEmpty()) return out;
        int anchor = 0;
        out.add(point(path.get(0)));
        for (int i = 2; i < path.size(); i++) {
            if (!lineClear(path.get(anchor), path.get(i))) {
                anchor = i - 1;
                out.add(point(path.get(anchor)));
            }
        }
        if (path.size() > 1) out.add(point(path.get(path.size() - 1)));
        return out;
    }

    private boolean lineClear(int a, int b) {
        int x0 = a % width;
        int y0 = a / width;
        int x1 = b % width;
        int y1 = b / width;
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int s = 1; s < steps; s++) {
            int x = (int) Math.round(x0 + (x1 - x0) * s / (double) steps);
            int y = (int) Math.round(y0 + (y1 - y0) * s / (double) steps);
            int i = y * width + x;
            if (!traversable(i) || obstacleDistance[i] <= softCells / 2) return false;
        }
        return true;
    }

    private int[] distanceToObstacles(int limit) {
        int[] distance = new int[cells.length];
        Arrays.fill(distance, Integer.MAX_VALUE);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < cells.length; i++) {
            if (FrontierFinder.isOccupied(cells[i])) {
                distance[i] = 0;
                queue.add(i);
            }
        }
        while (!queue.isEmpty()) {
            int i = queue.poll();
            if (distance[i] >= limit) continue;
            int cx = i % width;
            int cy = i / width;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int n = index(cx + dx, cy + dy);
                    if (n >= 0 && distance[n] > distance[i] + 1) {
                        distance[n] = distance[i] + 1;
                        queue.add(n);
                    }
                }
            }
        }
        return distance;
    }

    private int index(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return -1;
        return y * width + x;
    }

    private Point2D.Double point(int i) {
        return new Point2D.Double(grid.worldX(i % width), grid.worldY(i / width));
    }
}

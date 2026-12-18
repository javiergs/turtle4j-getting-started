package autonomy.explore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import autonomy.slam.OccupancyGrid;
import java.awt.geom.Point2D;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the {@code autonomy.explore} package: cell classification, frontier detection and path
 * planning on hand-built maps.
 */
class ExploreTest {

    private static final float FREE = -2f;
    private static final float WALL = 2f;

    /**
     * Fills a rectangle of cells, inclusive of both corners.
     *
     * @param grid grid that defines the geometry
     * @param cells snapshot to modify
     * @param x0 first column
     * @param y0 first row
     * @param x1 last column
     * @param y1 last row
     * @param value log-odds to write
     */
    private static void fill(OccupancyGrid grid, float[] cells, int x0, int y0, int x1, int y1, float value) {
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) cells[y * grid.width() + x] = value;
        }
    }

    /**
     * Log-odds thresholds split cells into free, occupied and unknown.
     */
    @Test
    void cellClassification() {
        assertTrue(FrontierFinder.isFree(-1f));
        assertTrue(FrontierFinder.isOccupied(1f));
        assertTrue(FrontierFinder.isUnknown(0f));
        assertTrue(FrontierFinder.isUnknown(0.5f));
        assertFalse(FrontierFinder.isUnknown(-0.6f));
    }

    /**
     * A free square in unknown space has one frontier around its edge, centered on a free cell.
     */
    @Test
    void openAreaHasOneFrontier() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 4.0, 0.0);
        float[] cells = new float[grid.width() * grid.height()];
        fill(grid, cells, 10, 10, 39, 39, FREE);

        List<FrontierFinder.Frontier> found = FrontierFinder.find(grid, cells, 8);

        assertEquals(1, found.size());
        FrontierFinder.Frontier f = found.get(0);
        assertEquals(116, f.size());
        assertTrue(FrontierFinder.isFree(cells[grid.cellY(f.y()) * grid.width() + grid.cellX(f.x())]));
    }

    /**
     * A free area fully closed by walls has nothing left to explore.
     */
    @Test
    void enclosedAreaHasNoFrontier() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 4.0, 0.0);
        float[] cells = new float[grid.width() * grid.height()];
        fill(grid, cells, 9, 9, 40, 40, WALL);
        fill(grid, cells, 10, 10, 39, 39, FREE);
        assertTrue(FrontierFinder.find(grid, cells, 8).isEmpty());
    }

    /**
     * Frontier clusters smaller than the minimum size are dropped.
     */
    @Test
    void smallFrontiersFiltered() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 4.0, 0.0);
        float[] cells = new float[grid.width() * grid.height()];
        fill(grid, cells, 20, 20, 21, 21, FREE);
        assertTrue(FrontierFinder.find(grid, cells, 8).isEmpty());
        assertEquals(1, FrontierFinder.find(grid, cells, 4).size());
    }

    /**
     * Builds a 6 x 6 m walled room split by a wall at column 60, with an optional 1 m doorway.
     *
     * @param grid grid that defines the geometry
     * @param doorway true to leave a gap in the middle wall
     * @return the snapshot
     */
    private static float[] splitRoom(OccupancyGrid grid, boolean doorway) {
        float[] cells = new float[grid.width() * grid.height()];
        Arrays.fill(cells, WALL);
        fill(grid, cells, 5, 5, 114, 114, FREE);
        fill(grid, cells, 60, 5, 60, 114, WALL);
        if (doorway) fill(grid, cells, 60, 50, 60, 69, FREE);
        return cells;
    }

    /**
     * The planner routes through the doorway, from start to goal.
     */
    @Test
    void plannerUsesDoorway() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 6.0, 0.0);
        PathPlanner planner = new PathPlanner(grid, splitRoom(grid, true), 0.27, 0.55);

        List<Point2D.Double> path = planner.plan(-1.5, -2.0, 1.5, -2.0);

        assertTrue(path.size() >= 3, "path bends through the doorway");
        assertTrue(path.get(0).distance(-1.5, -2.0) < 0.05);
        assertTrue(path.get(path.size() - 1).distance(1.5, -2.0) < 0.05);
        double wallX = grid.worldX(60);
        boolean crossed = false;
        for (int i = 1; i < path.size(); i++) {
            Point2D.Double a = path.get(i - 1);
            Point2D.Double b = path.get(i);
            if ((a.x - wallX) * (b.x - wallX) <= 0 && a.x != b.x) {
                double y = a.y + (b.y - a.y) * (wallX - a.x) / (b.x - a.x);
                assertTrue(Math.abs(y) < 0.5, "crossed the wall at y=" + y);
                crossed = true;
            }
        }
        assertTrue(crossed);
    }

    /**
     * Without a doorway there is no path.
     */
    @Test
    void plannerFindsNoPathThroughWall() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 6.0, 0.0);
        PathPlanner planner = new PathPlanner(grid, splitRoom(grid, false), 0.27, 0.55);
        assertTrue(planner.plan(-1.5, -2.0, 1.5, -2.0).isEmpty());
    }

    /**
     * Cells near walls and unknown cells are not traversable.
     */
    @Test
    void traversability() {
        OccupancyGrid grid = new OccupancyGrid(0.05, 6.0, 0.0);
        float[] cells = splitRoom(grid, true);
        fill(grid, cells, 20, 100, 30, 110, 0f);
        PathPlanner planner = new PathPlanner(grid, cells, 0.27, 0.55);
        assertTrue(planner.traversable(30 * grid.width() + 30));
        assertFalse(planner.traversable(30 * grid.width() + 57));
        assertFalse(planner.traversable(105 * grid.width() + 25));
    }
}

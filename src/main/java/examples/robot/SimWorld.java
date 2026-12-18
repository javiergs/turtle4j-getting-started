package examples.robot;

import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * A 2D world for the simulator, made of wall segments, plus a start pose for the robot.
 * Provides the ray casting used for simulated lidar and the collision test used for bumping.
 */
public final class SimWorld {
    private final String name;
    private final List<Line2D.Double> walls;
    private final double startX;
    private final double startY;
    private final double startTheta;

    /**
     * @param name name shown in window titles
     * @param walls wall segments in meters
     * @param startX robot start x in meters
     * @param startY robot start y in meters
     * @param startTheta robot start heading in radians
     */
    public SimWorld(String name, List<Line2D.Double> walls,
                    double startX, double startY, double startTheta) {
        this.name = name;
        this.walls = List.copyOf(walls);
        this.startX = startX;
        this.startY = startY;
        this.startTheta = startTheta;
    }

    /**
     * Builds the default 6 x 4 m room with a partial inner wall, a short wall stub, and two boxes.
     *
     * @return the default world
     */
    public static SimWorld defaultRoom() {
        List<Line2D.Double> walls = new ArrayList<>();
        addBox(walls, -3.0, -2.0, 3.0, 2.0);
        walls.add(new Line2D.Double(1.0, -2.0, 1.0, 0.4));
        walls.add(new Line2D.Double(-3.0, 0.6, -1.6, 0.6));
        addBox(walls, -0.6, 0.8, -0.1, 1.3);
        addBox(walls, 1.9, -0.9, 2.3, -0.5);
        return new SimWorld("default-room", walls, -2.2, -1.2, 0.0);
    }

    /**
     * Adds the four sides of an axis-aligned rectangle to a wall list.
     *
     * @param walls list to append to
     * @param minX left edge in meters
     * @param minY bottom edge in meters
     * @param maxX right edge in meters
     * @param maxY top edge in meters
     */
    public static void addBox(List<Line2D.Double> walls,
                              double minX, double minY, double maxX, double maxY) {
        walls.add(new Line2D.Double(minX, minY, maxX, minY));
        walls.add(new Line2D.Double(maxX, minY, maxX, maxY));
        walls.add(new Line2D.Double(maxX, maxY, minX, maxY));
        walls.add(new Line2D.Double(minX, maxY, minX, minY));
    }

    /**
     * Casts a ray and returns the distance to the nearest wall it hits.
     *
     * @param x ray origin x in meters
     * @param y ray origin y in meters
     * @param angle ray direction in radians
     * @param maxRange longest distance to report
     * @return distance in meters, or positive infinity if nothing is hit within {@code maxRange}
     */
    public double raycast(double x, double y, double angle, double maxRange) {
        double dx = Math.cos(angle);
        double dy = Math.sin(angle);
        double best = Double.POSITIVE_INFINITY;
        for (Line2D.Double wall : walls) {
            double sx = wall.x2 - wall.x1;
            double sy = wall.y2 - wall.y1;
            double denom = dx * sy - dy * sx;
            if (Math.abs(denom) < 1e-12) continue;
            double wx = wall.x1 - x;
            double wy = wall.y1 - y;
            double t = (wx * sy - wy * sx) / denom;
            double u = (wx * dy - wy * dx) / denom;
            if (t >= 0 && u >= 0 && u <= 1 && t < best) best = t;
        }
        return best <= maxRange ? best : Double.POSITIVE_INFINITY;
    }

    /**
     * Tells whether a circle of the given radius overlaps any wall.
     *
     * @param x circle center x in meters
     * @param y circle center y in meters
     * @param radius circle radius in meters
     * @return true if a wall is closer than {@code radius}
     */
    public boolean collides(double x, double y, double radius) {
        for (Line2D.Double wall : walls) {
            if (wall.ptSegDist(x, y) < radius) return true;
        }
        return false;
    }

    /**
     * @return bounding box of all walls, or a 2 x 2 m box around the origin if there are none
     */
    public Rectangle2D.Double bounds() {
        Rectangle2D.Double box = null;
        for (Line2D.Double wall : walls) {
            Rectangle2D r = wall.getBounds2D();
            if (box == null) box = new Rectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight());
            else box.add(r);
        }
        return box != null ? box : new Rectangle2D.Double(-1, -1, 2, 2);
    }

    /**
     * @return world name
     */
    public String name() {
        return name;
    }

    /**
     * @return unmodifiable list of wall segments
     */
    public List<Line2D.Double> walls() {
        return walls;
    }

    /**
     * @return robot start x in meters
     */
    public double startX() {
        return startX;
    }

    /**
     * @return robot start y in meters
     */
    public double startY() {
        return startY;
    }

    /**
     * @return robot start heading in radians
     */
    public double startTheta() {
        return startTheta;
    }
}

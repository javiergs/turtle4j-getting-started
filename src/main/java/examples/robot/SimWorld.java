package examples.robot;

import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

public final class SimWorld {
    private final String name;
    private final List<Line2D.Double> walls;
    private final double startX;
    private final double startY;
    private final double startTheta;

    public SimWorld(String name, List<Line2D.Double> walls,
                    double startX, double startY, double startTheta) {
        this.name = name;
        this.walls = List.copyOf(walls);
        this.startX = startX;
        this.startY = startY;
        this.startTheta = startTheta;
    }

    public static SimWorld defaultRoom() {
        List<Line2D.Double> walls = new ArrayList<>();
        addBox(walls, -3.0, -2.0, 3.0, 2.0);
        walls.add(new Line2D.Double(1.0, -2.0, 1.0, 0.4));
        walls.add(new Line2D.Double(-3.0, 0.6, -1.6, 0.6));
        addBox(walls, -0.6, 0.8, -0.1, 1.3);
        addBox(walls, 1.9, -0.9, 2.3, -0.5);
        return new SimWorld("default-room", walls, -2.2, -1.2, 0.0);
    }

    public static void addBox(List<Line2D.Double> walls,
                              double minX, double minY, double maxX, double maxY) {
        walls.add(new Line2D.Double(minX, minY, maxX, minY));
        walls.add(new Line2D.Double(maxX, minY, maxX, maxY));
        walls.add(new Line2D.Double(maxX, maxY, minX, maxY));
        walls.add(new Line2D.Double(minX, maxY, minX, minY));
    }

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

    public boolean collides(double x, double y, double radius) {
        for (Line2D.Double wall : walls) {
            if (wall.ptSegDist(x, y) < radius) return true;
        }
        return false;
    }

    public Rectangle2D.Double bounds() {
        Rectangle2D.Double box = null;
        for (Line2D.Double wall : walls) {
            Rectangle2D r = wall.getBounds2D();
            if (box == null) box = new Rectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight());
            else box.add(r);
        }
        return box != null ? box : new Rectangle2D.Double(-1, -1, 2, 2);
    }

    public String name() {
        return name;
    }

    public List<Line2D.Double> walls() {
        return walls;
    }

    public double startX() {
        return startX;
    }

    public double startY() {
        return startY;
    }

    public double startTheta() {
        return startTheta;
    }
}

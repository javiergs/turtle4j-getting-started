package autonomy.app;

import autonomy.io.RobotIO;
import autonomy.safety.CollisionDetector;
import autonomy.safety.SafeRobotIO;
import autonomy.sim.SimRobotIO;
import autonomy.sim.SimWorld;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import javax.swing.*;

/**
 * Top-down view of the simulated world: walls, the true robot pose, its lidar points and bump
 * state.
 * <p>
 * Run on its own it starts a simulator and drives it with the arrow keys through
 * {@link autonomy.safety.SafeRobotIO} ({@code --unsafe} disables the filter). Other programs reuse
 * {@link #open(SimRobotIO, RobotIO, Runnable)} as a second window.
 */
public final class SimViewer {
    private static final double DRIVE_LINEAR = 0.25;
    private static final double DRIVE_ANGULAR = 0.8;
    /**
     * Badge color for SIM mode.
     */
    static final Color SIM_COLOR = new Color(30, 150, 70);

    private SimViewer() { }

    /**
     * Starts the default room simulation and the world window, and blocks until it is closed.
     *
     * @param args {@code --unsafe} to drive without the collision filter
     * @throws Exception if the window cannot be created
     */
    public static void main(String[] args) throws Exception {
        boolean unsafe = List.of(args).contains("--unsafe");
        SimRobotIO sim = new SimRobotIO(SimWorld.defaultRoom());
        RobotIO driver = unsafe ? sim
                : new SafeRobotIO(sim, new CollisionDetector(CollisionDetector.Config.defaults()));
        CountDownLatch closed = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> open(sim, driver, () -> {
            driver.close();
            closed.countDown();
        }));
        sim.start();
        System.out.println("Mode: SIM — " + driver.describe() + " — arrow keys drive, space stops.");
        closed.await();
    }

    /**
     * Opens a world window for a running simulator.
     *
     * @param sim simulator to draw
     * @param driver robot to drive with the arrow keys, or null for a view-only window
     * @param onClose called when the window closes
     * @return the visible frame
     */
    public static JFrame open(SimRobotIO sim, RobotIO driver, Runnable onClose) {
        String hint = driver != null ? "arrow keys drive" : "view only";
        JFrame frame = new JFrame("SIM — world view (" + sim.world().name() + ", " + hint + ")");
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        WorldPanel panel = new WorldPanel(sim, driver);
        frame.add(panel);

        Timer repaint = new Timer(50, event -> panel.repaint());
        if (driver != null) {
            DriveRobot.DriveKeys keys = new DriveRobot.DriveKeys(panel, driver, DRIVE_LINEAR, DRIVE_ANGULAR, () -> { });
            keys.attach(frame, onClose);
            keys.start();
        } else {
            frame.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    onClose.run();
                }
            });
        }
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent event) {
                repaint.stop();
            }
        });

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        repaint.start();
        return frame;
    }

    /**
     * Draws a rounded, colored label such as the mode badge, right-aligned at a point.
     *
     * @param g graphics to draw on
     * @param label text
     * @param color background color
     * @param rightX right edge in pixels
     * @param topY top edge in pixels
     */
    static void drawBadge(Graphics2D g, String label, Color color, int rightX, int topY) {
        Font old = g.getFont();
        g.setFont(old.deriveFont(Font.BOLD, 14f));
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(label) + 20;
        int h = fm.getHeight() + 6;
        g.setColor(color);
        g.fillRoundRect(rightX - w, topY, w, h, 10, 10);
        g.setColor(Color.WHITE);
        g.drawString(label, rightX - w + 10, topY + fm.getAscent() + 3);
        g.setFont(old);
    }

    /**
     * Paints the world, robot, scan points and status for one simulator.
     */
    private static final class WorldPanel extends JPanel {
        private static final int MARGIN = 50;
        private final SimRobotIO robot;
        private final RobotIO driver;

        WorldPanel(SimRobotIO robot, RobotIO driver) {
            this.robot = robot;
            this.driver = driver;
            setPreferredSize(new Dimension(900, 650));
            setBackground(Color.WHITE);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

                Rectangle2D.Double b = robot.world().bounds();
                double scale = Math.min((getWidth() - 2.0 * MARGIN) / b.width,
                        (getHeight() - 2.0 * MARGIN) / b.height);
                double ox = (getWidth() - b.width * scale) / 2.0;
                double oy = (getHeight() - b.height * scale) / 2.0;
                Projector p = new Projector(b, scale, ox, oy);

                g.setColor(new Color(235, 235, 235));
                for (int x = (int) Math.ceil(b.getMinX()); x <= b.getMaxX(); x++) {
                    g.drawLine(p.x(x), p.y(b.getMinY()), p.x(x), p.y(b.getMaxY()));
                }
                for (int y = (int) Math.ceil(b.getMinY()); y <= b.getMaxY(); y++) {
                    g.drawLine(p.x(b.getMinX()), p.y(y), p.x(b.getMaxX()), p.y(y));
                }

                g.setColor(Color.BLACK);
                g.setStroke(new BasicStroke(3f));
                for (Line2D.Double wall : robot.world().walls()) {
                    g.drawLine(p.x(wall.x1), p.y(wall.y1), p.x(wall.x2), p.y(wall.y2));
                }
                g.setStroke(new BasicStroke(1f));

                SimRobotIO.PosedScan posed = robot.lastScan();
                if (posed != null) {
                    var scan = posed.scan();
                    var sp = posed.pose();
                    for (int i = 0; i < scan.ranges().length; i++) {
                        if (!scan.isValid(i)) continue;
                        double a = sp.theta() + scan.angle(i);
                        double hx = sp.x() + scan.ranges()[i] * Math.cos(a);
                        double hy = sp.y() + scan.ranges()[i] * Math.sin(a);
                        if (i % 12 == 0) {
                            g.setColor(new Color(255, 120, 120, 60));
                            g.drawLine(p.x(sp.x()), p.y(sp.y()), p.x(hx), p.y(hy));
                        }
                        g.setColor(new Color(220, 40, 40));
                        g.fillOval(p.x(hx) - 2, p.y(hy) - 2, 4, 4);
                    }
                }

                SimRobotIO.Pose pose = robot.truePose();
                int r = (int) Math.round(SimRobotIO.ROBOT_RADIUS * scale);
                g.setColor(robot.isBumped() ? new Color(230, 80, 60) : new Color(120, 170, 230));
                g.fillOval(p.x(pose.x()) - r, p.y(pose.y()) - r, 2 * r, 2 * r);
                g.setColor(Color.DARK_GRAY);
                g.drawOval(p.x(pose.x()) - r, p.y(pose.y()) - r, 2 * r, 2 * r);
                g.drawLine(p.x(pose.x()), p.y(pose.y()),
                        p.x(pose.x() + SimRobotIO.ROBOT_RADIUS * Math.cos(pose.theta())),
                        p.y(pose.y() + SimRobotIO.ROBOT_RADIUS * Math.sin(pose.theta())));

                g.setColor(Color.DARK_GRAY);
                g.drawString(String.format("Pose x=%.2f m  y=%.2f m  θ=%+.0f°%s   |   Grid: 1 m",
                        pose.x(), pose.y(), Math.toDegrees(pose.theta()),
                        robot.isBumped() ? "   BUMPED" : ""), 15, 20);
                if (driver instanceof SafeRobotIO safe) {
                    g.drawString(safe.status().summary(), 15, 38);
                    SafeRobotIO.Command c = safe.lastCommand();
                    if (c.limited()) {
                        g.setColor(new Color(200, 110, 0));
                        g.drawString("Limited: " + c.reason(), 15, 56);
                    }
                } else if (driver != null) {
                    g.setColor(new Color(200, 40, 40));
                    g.drawString("Safety filter OFF (--unsafe)", 15, 38);
                }
                drawBadge(g, "SIM", SIM_COLOR, getWidth() - 12, 8);
            } finally {
                g.dispose();
            }
        }
    }

    /**
     * Maps world meters to panel pixels, with y pointing up.
     */
    private record Projector(Rectangle2D.Double b, double scale, double ox, double oy) {
        int x(double wx) {
            return (int) Math.round(ox + (wx - b.getMinX()) * scale);
        }

        int y(double wy) {
            return (int) Math.round(oy + (b.getMaxY() - wy) * scale);
        }
    }
}

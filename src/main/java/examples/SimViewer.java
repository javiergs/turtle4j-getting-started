package examples;

import examples.robot.SimRobotIO;
import examples.robot.SimWorld;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import javax.swing.*;

public final class SimViewer {
    private static final double DRIVE_LINEAR = 0.25;
    private static final double DRIVE_ANGULAR = 0.8;
    static final Color SIM_COLOR = new Color(30, 150, 70);

    private SimViewer() { }

    public static void main(String[] args) throws Exception {
        SimRobotIO robot = new SimRobotIO(SimWorld.defaultRoom());
        CountDownLatch closed = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> open(robot, () -> {
            robot.close();
            closed.countDown();
        }));
        robot.start();
        System.out.println("Mode: SIM " + robot.world().name() + " — arrow keys drive, space stops.");
        closed.await();
    }

    public static JFrame open(SimRobotIO robot, Runnable onClose) {
        JFrame frame = new JFrame("SIM — world view (" + robot.world().name() + ")");
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        WorldPanel panel = new WorldPanel(robot);
        frame.add(panel);

        Set<String> held = new HashSet<>();
        InputMap input = panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actions = panel.getActionMap();
        for (String key : new String[] {"UP", "DOWN", "LEFT", "RIGHT"}) {
            input.put(KeyStroke.getKeyStroke("pressed " + key), "press-" + key);
            input.put(KeyStroke.getKeyStroke("released " + key), "release-" + key);
            actions.put("press-" + key, action(() -> held.add(key)));
            actions.put("release-" + key, action(() -> held.remove(key)));
        }
        input.put(KeyStroke.getKeyStroke("pressed SPACE"), "stop");
        actions.put("stop", action(held::clear));

        Timer timer = new Timer(50, event -> {
            double v = (held.contains("UP") ? DRIVE_LINEAR : 0) - (held.contains("DOWN") ? DRIVE_LINEAR : 0);
            double w = (held.contains("LEFT") ? DRIVE_ANGULAR : 0) - (held.contains("RIGHT") ? DRIVE_ANGULAR : 0);
            if (v != 0 || w != 0) robot.setVelocity(v, w);
            else robot.stop();
            panel.repaint();
        });

        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowDeactivated(WindowEvent event) {
                held.clear();
            }

            @Override public void windowClosed(WindowEvent event) {
                timer.stop();
                robot.stop();
                onClose.run();
            }
        });

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        timer.start();
        return frame;
    }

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

    private static AbstractAction action(Runnable body) {
        return new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                body.run();
            }
        };
    }

    private static final class WorldPanel extends JPanel {
        private static final int MARGIN = 50;
        private final SimRobotIO robot;

        WorldPanel(SimRobotIO robot) {
            this.robot = robot;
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
                g.drawString(String.format("Pose x=%.2f m  y=%.2f m  θ=%+.0f°%s   |   Arrows drive, Space stops, Grid: 1 m",
                        pose.x(), pose.y(), Math.toDegrees(pose.theta()),
                        robot.isBumped() ? "   BUMPED" : ""), 15, 20);
                drawBadge(g, "SIM", SIM_COLOR, getWidth() - 12, 8);
            } finally {
                g.dispose();
            }
        }
    }

    private record Projector(Rectangle2D.Double b, double scale, double ox, double oy) {
        int x(double wx) {
            return (int) Math.round(ox + (wx - b.getMinX()) * scale);
        }

        int y(double wy) {
            return (int) Math.round(oy + (b.getMaxY() - wy) * scale);
        }
    }
}

package examples;

import examples.robot.CollisionDetector;
import examples.robot.OccupancyGrid;
import examples.robot.ReplayRobotIO;
import examples.robot.RobotIO;
import examples.robot.RosRobotIO;
import examples.robot.SafeRobotIO;
import examples.robot.SimRobotIO;
import examples.robot.SimWorld;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;

public final class MapViewer {
    private static final double RESOLUTION = 0.05;
    private static final double MAP_SIZE = 20.0;
    private static final double SIM_LINEAR = 0.25;
    private static final double SIM_ANGULAR = 0.8;
    private static final double REAL_LINEAR = 0.10;
    private static final double REAL_ANGULAR = 0.5;
    private static final double TRAIL_STEP = 0.03;

    private MapViewer() { }

    public static void main(String[] args) throws Exception {
        Options o = Options.parse(args);

        SimRobotIO sim = o.mode == LiveScan.Mode.SIM ? new SimRobotIO(SimWorld.defaultRoom()) : null;
        RobotIO base = switch (o.mode) {
            case SIM -> sim;
            case REPLAY -> new ReplayRobotIO(Path.of(o.replay), o.speed, o.loop);
            case REAL -> RosRobotIO.connect(o.endpoint, "/scan", o.cmdTopic);
        };
        CollisionDetector.Config zones = CollisionDetector.Config.defaults().withLidarOffsetDegrees(o.lidarOffset);
        boolean filtered = !o.unsafe && o.mode != LiveScan.Mode.REPLAY;
        RobotIO driver = filtered ? new SafeRobotIO(base, new CollisionDetector(zones)) : base;

        OccupancyGrid grid = new OccupancyGrid(RESOLUTION, MAP_SIZE, SimRobotIO.ROBOT_RADIUS);
        AtomicReference<RobotIO.Pose> latestPose = new AtomicReference<>();
        MapPanel panel = new MapPanel(o.mode, grid, driver, sim);

        base.addPoseListener(pose -> {
            latestPose.set(pose);
            panel.addOdomTrail(pose);
            if (sim != null) panel.addTrueTrail(sim.trueRelativePose());
        });
        driver.addScanListener(scan -> {
            RobotIO.Pose pose = latestPose.get();
            if (pose != null) grid.integrate(scan, pose, zones.lidarOffsetRad());
        });

        System.out.println("Mode: " + o.mode + " — " + driver.describe() + " — mapping from /odom + /scan");

        double linear = sim != null ? SIM_LINEAR : REAL_LINEAR;
        double angular = sim != null ? SIM_ANGULAR : REAL_ANGULAR;
        CountDownLatch closed = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame(o.mode + " — Map (" + driver.describe() + ")");
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.add(panel);
            panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("pressed C"), "clear");
            panel.getActionMap().put("clear", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    grid.clear();
                    panel.clearTrails();
                }
            });
            DriveRobot.DriveKeys keys = new DriveRobot.DriveKeys(panel, driver, linear, angular, panel::repaint);
            keys.attach(frame, () -> {
                driver.close();
                closed.countDown();
            });
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            keys.start();
        });
        if (sim != null) sim.start();
        if (base instanceof ReplayRobotIO replay) replay.start();
        closed.await();
    }

    private static final class MapPanel extends JPanel {
        private final LiveScan.Mode mode;
        private final OccupancyGrid grid;
        private final RobotIO driver;
        private final SimRobotIO sim;
        private final List<RobotIO.Pose> odomTrail = new ArrayList<>();
        private final List<RobotIO.Pose> trueTrail = new ArrayList<>();
        private final BufferedImage image;

        MapPanel(LiveScan.Mode mode, OccupancyGrid grid, RobotIO driver, SimRobotIO sim) {
            this.mode = mode;
            this.grid = grid;
            this.driver = driver;
            this.sim = sim;
            this.image = new BufferedImage(grid.width(), grid.height(), BufferedImage.TYPE_INT_RGB);
            setPreferredSize(new Dimension(820, 820));
            setBackground(new Color(205, 205, 205));
        }

        synchronized void addOdomTrail(RobotIO.Pose pose) {
            addIfMoved(odomTrail, pose);
        }

        synchronized void addTrueTrail(RobotIO.Pose pose) {
            addIfMoved(trueTrail, pose);
        }

        synchronized void clearTrails() {
            odomTrail.clear();
            trueTrail.clear();
        }

        private static void addIfMoved(List<RobotIO.Pose> trail, RobotIO.Pose pose) {
            if (trail.isEmpty() || trail.get(trail.size() - 1).distanceTo(pose) >= TRAIL_STEP) trail.add(pose);
            else trail.set(trail.size() - 1, pose);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                renderGrid();

                double cellPx = Math.min(getWidth(), getHeight()) / (double) grid.width();
                int size = (int) Math.round(cellPx * grid.width());
                int left = (getWidth() - size) / 2;
                int top = (getHeight() - size) / 2;
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                g.drawImage(image, left, top, size, size, null);
                Projector p = new Projector(grid, left, top, cellPx);

                List<RobotIO.Pose> odom;
                List<RobotIO.Pose> truth;
                synchronized (this) {
                    odom = List.copyOf(odomTrail);
                    truth = List.copyOf(trueTrail);
                }
                drawTrail(g, p, truth, new Color(30, 150, 70));
                drawTrail(g, p, odom, new Color(40, 90, 200));
                if (!truth.isEmpty()) drawRobot(g, p, truth.get(truth.size() - 1), new Color(30, 150, 70), false);
                if (!odom.isEmpty()) drawRobot(g, p, odom.get(odom.size() - 1), new Color(40, 90, 200), true);

                g.setColor(Color.DARK_GRAY);
                String pose = odom.isEmpty() ? "waiting for /odom"
                        : String.format("odom x=%.2f y=%.2f θ=%+.0f°", odom.get(odom.size() - 1).x(),
                        odom.get(odom.size() - 1).y(), Math.toDegrees(odom.get(odom.size() - 1).theta()));
                g.drawString(pose + "   scans=" + grid.scansIntegrated()
                        + "   cell " + (int) Math.round(grid.resolution() * 100) + " cm   C clears", 15, 20);
                if (!odom.isEmpty() && !truth.isEmpty()) {
                    RobotIO.Pose o = odom.get(odom.size() - 1);
                    RobotIO.Pose t = truth.get(truth.size() - 1);
                    double headingErr = Math.toDegrees(Math.atan2(Math.sin(o.theta() - t.theta()), Math.cos(o.theta() - t.theta())));
                    g.drawString(String.format("drift vs truth: %.2f m, %+.1f°   (blue = odom, green = truth)",
                            o.distanceTo(t), headingErr), 15, 38);
                }
                if (driver instanceof SafeRobotIO safe) g.drawString(safe.status().summary(), 15, getHeight() - 12);
                SimViewer.drawBadge(g, mode.name(), mode.color, getWidth() - 12, 8);
            } finally {
                g.dispose();
            }
        }

        private void renderGrid() {
            float[] cells = grid.snapshot();
            int w = grid.width();
            int h = grid.height();
            for (int cy = 0; cy < h; cy++) {
                for (int cx = 0; cx < w; cx++) {
                    double prob = 1.0 - 1.0 / (1.0 + Math.exp(cells[cy * w + cx]));
                    int shade = (int) Math.round(255 * (1.0 - prob));
                    image.setRGB(cx, h - 1 - cy, (shade << 16) | (shade << 8) | shade);
                }
            }
        }

        private static void drawTrail(Graphics2D g, Projector p, List<RobotIO.Pose> trail, Color color) {
            if (trail.size() < 2) return;
            Path2D.Double path = new Path2D.Double();
            path.moveTo(p.x(trail.get(0).x()), p.y(trail.get(0).y()));
            for (RobotIO.Pose pose : trail) path.lineTo(p.x(pose.x()), p.y(pose.y()));
            g.setColor(color);
            g.setStroke(new BasicStroke(2f));
            g.draw(path);
            g.setStroke(new BasicStroke(1f));
        }

        private static void drawRobot(Graphics2D g, Projector p, RobotIO.Pose pose, Color color, boolean filled) {
            double r = SimRobotIO.ROBOT_RADIUS * p.pxPerMeter();
            double cx = p.x(pose.x());
            double cy = p.y(pose.y());
            g.setColor(color);
            Shape body = new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r);
            if (filled) g.fill(body);
            else g.draw(body);
            g.setColor(filled ? Color.WHITE : color);
            g.drawLine((int) cx, (int) cy,
                    (int) Math.round(cx + r * Math.cos(pose.theta())),
                    (int) Math.round(cy - r * Math.sin(pose.theta())));
        }
    }

    private record Projector(OccupancyGrid grid, int left, int top, double cellPx) {
        double pxPerMeter() {
            return cellPx / grid.resolution();
        }

        double x(double wx) {
            return left + (wx - grid.originX()) * pxPerMeter();
        }

        double y(double wy) {
            return top + grid.height() * cellPx - (wy - grid.originY()) * pxPerMeter();
        }
    }

    private static final class Options {
        LiveScan.Mode mode;
        String endpoint = "ws://192.168.185.3:9090";
        String cmdTopic = "/cmd_vel_unstamped";
        String replay;
        double speed = 1.0;
        double lidarOffset;
        boolean loop;
        boolean unsafe;

        static Options parse(String[] args) {
            Options o = new Options();
            boolean sim = false;
            boolean real = false;
            List<String> positional = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--sim" -> sim = true;
                    case "--real" -> real = true;
                    case "--replay" -> o.replay = value(args, ++i, "--replay");
                    case "--speed" -> o.speed = Double.parseDouble(value(args, ++i, "--speed"));
                    case "--loop" -> o.loop = true;
                    case "--unsafe" -> o.unsafe = true;
                    case "--cmd" -> o.cmdTopic = value(args, ++i, "--cmd");
                    case "--lidar-offset" -> o.lidarOffset = Double.parseDouble(value(args, ++i, "--lidar-offset"));
                    default -> {
                        if (args[i].startsWith("--")) throw new IllegalArgumentException("Unknown option: " + args[i]);
                        positional.add(args[i]);
                    }
                }
            }
            boolean replay = o.replay != null;
            if ((sim ? 1 : 0) + (real ? 1 : 0) + (replay ? 1 : 0) != 1) {
                throw new IllegalArgumentException("Choose exactly one mode: --sim, --real, or --replay <session>");
            }
            if (!real && !positional.isEmpty()) throw new IllegalArgumentException("An endpoint only applies to --real mode");
            if (!positional.isEmpty()) o.endpoint = positional.get(0);
            o.mode = sim ? LiveScan.Mode.SIM : replay ? LiveScan.Mode.REPLAY : LiveScan.Mode.REAL;
            return o;
        }

        private static String value(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException(flag + " needs a value");
            return args[index];
        }
    }
}

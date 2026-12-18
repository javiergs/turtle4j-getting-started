package examples;

import examples.robot.CollisionDetector;
import examples.robot.Explorer;
import examples.robot.FrontierFinder;
import examples.robot.OccupancyGrid;
import examples.robot.ReplayRobotIO;
import examples.robot.RobotIO;
import examples.robot.RosRobotIO;
import examples.robot.SafeRobotIO;
import examples.robot.SimRobotIO;
import examples.robot.SimWorld;
import examples.robot.SlamMapper;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;

/**
 * Live occupancy-grid mapping, scan-matching SLAM and autonomous exploration in one window.
 * <p>
 * Odometry and scans from the selected source feed a {@link examples.robot.SlamMapper}, which
 * builds a
 * 40 x 40 m map at 5 cm resolution. The map is anchored at the first odometry pose. The view draws
 * the
 * map, the raw odometry trail (blue), the scan-matched trail (purple) and, in SIM, ground truth
 * (green)
 * with the error of each estimate.
 * <p>
 * Usage: {@code --sim}, {@code --real [endpoint]} or {@code --replay <session> [--speed x]
 * [--loop]},
 * plus optional {@code --no-match} (odometry only), {@code --lidar-offset <deg>}, {@code --cmd
 * <topic>}
 * and {@code --unsafe}. Keys: arrows drive, space stops, C clears the map, E starts or stops
 * {@link examples.robot.Explorer} (SIM and REAL with the safety filter only).
 */
public final class MapViewer {
    private static final double RESOLUTION = 0.05;
    private static final double MAP_SIZE = 40.0;
    private static final double SIM_LINEAR = 0.25;
    private static final double SIM_ANGULAR = 0.8;
    private static final double REAL_LINEAR = 0.10;
    private static final double REAL_ANGULAR = 0.5;
    private static final double TRAIL_STEP = 0.03;
    private static final double EXPLORE_SIM_LINEAR = 0.22;

    private MapViewer() { }

    /**
     * Wires the robot source, mapper, explorer and window together, and blocks until the window is
     * closed.
     *
     * @param args command-line options described in the class documentation
     * @throws Exception if the robot or replay cannot be opened
     */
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
        SlamMapper mapper = new SlamMapper(grid, zones.lidarOffsetRad(), !o.noMatch);
        double linear = sim != null ? SIM_LINEAR : REAL_LINEAR;
        double angular = sim != null ? SIM_ANGULAR : REAL_ANGULAR;
        Explorer explorer = driver instanceof SafeRobotIO
                ? new Explorer(driver, mapper, grid, sim != null ? EXPLORE_SIM_LINEAR : REAL_LINEAR, angular)
                : null;
        MapPanel panel = new MapPanel(o.mode, grid, mapper, driver, explorer);

        AtomicReference<RobotIO.Pose> odomStart = new AtomicReference<>();
        base.addPoseListener(raw -> {
            odomStart.compareAndSet(null, SlamMapper.inverse(raw));
            RobotIO.Pose pose = SlamMapper.compose(odomStart.get(), raw);
            mapper.onPose(pose);
            panel.addOdomTrail(pose);
            if (sim != null) panel.addTrueTrail(sim.trueRelativePose());
        });
        driver.addScanListener(scan -> {
            mapper.onScan(scan);
            RobotIO.Pose mapPose = mapper.mapPose();
            if (mapPose != null) panel.addMapTrail(mapPose);
        });

        System.out.println("Mode: " + o.mode + " — " + driver.describe() + " — mapping from /odom + /scan"
                + (o.noMatch ? " (scan matching OFF)" : " with scan matching"));

        CountDownLatch closed = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame(o.mode + " — Map (" + driver.describe() + ")");
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.add(panel);
            panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("pressed C"), "clear");
            panel.getActionMap().put("clear", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    if (explorer != null) explorer.stop();
                    mapper.reset();
                    panel.clearTrails();
                }
            });
            panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("pressed E"), "explore");
            panel.getActionMap().put("explore", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    if (explorer == null) {
                        System.out.println("Exploration needs SIM or REAL mode with the safety filter on.");
                    } else if (explorer.running()) {
                        explorer.stop();
                    } else {
                        explorer.start();
                    }
                }
            });
            DriveRobot.DriveKeys keys = new DriveRobot.DriveKeys(panel, driver, linear, angular, panel::repaint);
            keys.attach(frame, () -> {
                if (explorer != null) explorer.close();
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

    /**
     * Renders the map, trails, robot poses, exploration overlay and status lines.
     */
    private static final class MapPanel extends JPanel {
        private static final Color ODOM = new Color(40, 90, 200);
        private static final Color MAP = new Color(150, 50, 190);
        private static final Color TRUTH = new Color(30, 150, 70);

        private final LiveScan.Mode mode;
        private final OccupancyGrid grid;
        private final SlamMapper mapper;
        private static final Color PLAN = new Color(240, 130, 0);
        private static final Color FRONTIER = new Color(0, 170, 200);

        private final RobotIO driver;
        private final Explorer explorer;
        private final List<RobotIO.Pose> odomTrail = new ArrayList<>();
        private final List<RobotIO.Pose> mapTrail = new ArrayList<>();
        private final List<RobotIO.Pose> trueTrail = new ArrayList<>();
        private final BufferedImage image;

        MapPanel(LiveScan.Mode mode, OccupancyGrid grid, SlamMapper mapper, RobotIO driver, Explorer explorer) {
            this.mode = mode;
            this.grid = grid;
            this.mapper = mapper;
            this.driver = driver;
            this.explorer = explorer;
            this.image = new BufferedImage(grid.width(), grid.height(), BufferedImage.TYPE_INT_RGB);
            setPreferredSize(new Dimension(820, 820));
            setBackground(new Color(205, 205, 205));
        }

        /**
         * Appends a raw odometry pose to the blue trail.
         */
        synchronized void addOdomTrail(RobotIO.Pose pose) {
            addIfMoved(odomTrail, pose);
        }

        /**
         * Appends a ground-truth pose to the green trail.
         */
        synchronized void addTrueTrail(RobotIO.Pose pose) {
            addIfMoved(trueTrail, pose);
        }

        /**
         * Appends a scan-matched pose to the purple trail.
         */
        synchronized void addMapTrail(RobotIO.Pose pose) {
            addIfMoved(mapTrail, pose);
        }

        /**
         * Empties all trails.
         */
        synchronized void clearTrails() {
            odomTrail.clear();
            mapTrail.clear();
            trueTrail.clear();
        }

        /**
         * Appends a pose if it is at least 3 cm from the last one, otherwise replaces the last
         * one.
         */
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
                List<RobotIO.Pose> map;
                List<RobotIO.Pose> truth;
                synchronized (this) {
                    odom = List.copyOf(odomTrail);
                    map = List.copyOf(mapTrail);
                    truth = List.copyOf(trueTrail);
                }
                if (explorer != null) drawExploration(g, p);
                drawTrail(g, p, truth, TRUTH);
                drawTrail(g, p, odom, ODOM);
                if (mapper.matching()) drawTrail(g, p, map, MAP);
                if (!truth.isEmpty()) drawRobot(g, p, last(truth), TRUTH, false);
                if (!odom.isEmpty()) drawRobot(g, p, last(odom), ODOM, !mapper.matching());
                if (mapper.matching() && !map.isEmpty()) drawRobot(g, p, last(map), MAP, true);

                g.setColor(Color.DARK_GRAY);
                RobotIO.Pose current = mapper.matching() && !map.isEmpty() ? last(map) : odom.isEmpty() ? null : last(odom);
                String pose = current == null ? "waiting for /odom"
                        : String.format("map x=%.2f y=%.2f θ=%+.0f°", current.x(), current.y(), Math.toDegrees(current.theta()));
                String matching = mapper.matching()
                        ? String.format("   matches %d ok / %d rejected", mapper.matched(), mapper.rejected())
                        : "   matching OFF";
                g.drawString(pose + "   scans=" + grid.scansIntegrated() + matching + "   C clears", 15, 20);
                String legend = mapper.matching() ? "blue = odom, purple = scan-matched" : "blue = odom";
                if (!truth.isEmpty()) {
                    RobotIO.Pose t = last(truth);
                    StringBuilder line = new StringBuilder("error vs truth:");
                    if (!odom.isEmpty()) line.append(" odom ").append(error(last(odom), t));
                    if (mapper.matching() && !map.isEmpty()) line.append("   matched ").append(error(last(map), t));
                    g.drawString(line + "   (" + legend + ", green = truth)", 15, 38);
                } else {
                    g.drawString(legend, 15, 38);
                }
                g.setColor(Color.DARK_GRAY);
                if (explorer != null) {
                    g.drawString(explorer.status() + "   E toggles exploring", 15, 56);
                }
                if (driver instanceof SafeRobotIO safe) g.drawString(safe.status().summary(), 15, getHeight() - 12);
                SimViewer.drawBadge(g, mode.name(), mode.color, getWidth() - 12, 8);
            } finally {
                g.dispose();
            }
        }

        /**
         * Draws frontiers, the planned path and the current target.
         */
        private void drawExploration(Graphics2D g, Projector p) {
            g.setColor(FRONTIER);
            for (FrontierFinder.Frontier f : explorer.frontiers()) {
                double r = Math.min(8, 3 + f.size() / 10.0);
                g.fill(new Ellipse2D.Double(p.x(f.x()) - r, p.y(f.y()) - r, 2 * r, 2 * r));
            }
            List<Point2D.Double> plan = explorer.path();
            if (plan.size() >= 2) {
                Path2D.Double line = new Path2D.Double();
                line.moveTo(p.x(plan.get(0).x), p.y(plan.get(0).y));
                for (Point2D.Double pt : plan) line.lineTo(p.x(pt.x), p.y(pt.y));
                g.setColor(PLAN);
                g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        1f, new float[] {6f, 5f}, 0f));
                g.draw(line);
                g.setStroke(new BasicStroke(1f));
            }
            Point2D.Double target = explorer.target();
            if (target != null) {
                g.setColor(PLAN);
                g.setStroke(new BasicStroke(2.5f));
                g.draw(new Ellipse2D.Double(p.x(target.x) - 9, p.y(target.y) - 9, 18, 18));
                g.setStroke(new BasicStroke(1f));
            }
        }

        /**
         * Returns the newest pose of a non-empty trail.
         */
        private static RobotIO.Pose last(List<RobotIO.Pose> trail) {
            return trail.get(trail.size() - 1);
        }

        /**
         * Formats the position and heading error of an estimate against ground truth.
         */
        private static String error(RobotIO.Pose estimate, RobotIO.Pose truth) {
            double heading = Math.toDegrees(Math.atan2(Math.sin(estimate.theta() - truth.theta()),
                    Math.cos(estimate.theta() - truth.theta())));
            return String.format("%.2f m %+.1f°", estimate.distanceTo(truth), heading);
        }

        /**
         * Copies the grid into the backing image as grayscale: white free, black occupied, gray
         * unknown.
         */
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

        /**
         * Draws a trail as a polyline.
         */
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

        /**
         * Draws the robot footprint with a heading line.
         */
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

    /**
     * Maps world meters to panel pixels for the map image, with y pointing up.
     */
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

    /**
     * Command-line options for MapViewer.
     */
    private static final class Options {
        LiveScan.Mode mode;
        String endpoint = "ws://192.168.185.3:9090";
        String cmdTopic = "/cmd_vel_unstamped";
        String replay;
        double speed = 1.0;
        double lidarOffset;
        boolean loop;
        boolean noMatch;
        boolean unsafe;

        /**
         * Parses the arguments; exactly one mode is required.
         *
         * @param args command-line arguments
         * @return parsed options
         * @throws IllegalArgumentException on invalid input
         */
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
                    case "--no-match" -> o.noMatch = true;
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

        /**
         * Returns the value following a flag, or fails if it is missing.
         */
        private static String value(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException(flag + " needs a value");
            return args[index];
        }
    }
}

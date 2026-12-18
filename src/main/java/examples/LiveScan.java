package examples;

import examples.robot.CollisionDetector;
import examples.robot.ReplayRobotIO;
import examples.robot.RobotIO;
import examples.robot.RosRobotIO;
import examples.robot.SafeRobotIO;
import examples.robot.SessionRecorder;
import examples.robot.SimRobotIO;
import examples.robot.SimWorld;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Point2D;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import javax.swing.*;

/**
 * Live top-down lidar view with collision zones, and the program that records sessions.
 * <p>
 * Shows each scan as points around the robot, the nearest return, and the four
 * {@link examples.robot.CollisionDetector} zones colored by level. Runs in one of three modes:
 * <ul>
 * <li>REAL: {@code [endpoint] [scanTopic]} or {@code --real}; never publishes to the robot.</li>
 * <li>SIM: {@code --sim}; also opens {@link SimViewer} for driving with the arrow keys.</li>
 * <li>REPLAY: {@code --replay <session> [--speed x] [--loop]}.</li>
 * </ul>
 * {@code --record} saves {@code /scan} and {@code /odom} to {@code
 * recordings/<timestamp>/session.jsonl}.
 * {@code --lidar-offset <deg>} rotates lidar angle 0 to robot forward (90 on the TurtleBot 4).
 */
public class LiveScan {
    /**
     * Parses the options, opens the selected robot source and the window, and blocks until the
     * window
     * is closed.
     *
     * @param args command-line options described in the class documentation
     * @throws Exception if the robot or replay cannot be opened
     */
    public static void main(String[] args) throws Exception {
        Options options = Options.parse(args);

        CollisionDetector.Config zones = CollisionDetector.Config.defaults()
                .withLidarOffsetDegrees(options.lidarOffset);
        CollisionDetector display = new CollisionDetector(zones);
        SimRobotIO sim = options.mode == Mode.SIM ? new SimRobotIO(SimWorld.defaultRoom()) : null;

        RobotIO robot = switch (options.mode) {
            case SIM -> new SafeRobotIO(sim, new CollisionDetector(zones));
            case REPLAY -> new ReplayRobotIO(Path.of(options.replay), options.speed, options.loop);
            case REAL -> RosRobotIO.connect(options.endpoint, options.scanTopic, "/cmd_vel_unstamped");
        };
        Mode mode = options.mode;
        System.out.println("Mode: " + mode + " — " + robot.describe());

        SessionRecorder recorder = options.record ? new SessionRecorder(Path.of("recordings")) : null;
        if (recorder != null) {
            System.out.println("Recording /scan and /odom to " + recorder.folder().toAbsolutePath());
            (sim != null ? sim : robot).addPoseListener(recorder::recordPose);
        }

        CountDownLatch closed = new CountDownLatch(1);
        ScanPanel[] panelRef = new ScanPanel[1];
        String source = robot.describe();

        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame(mode + " — Lidar live (" + source + ")");
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            ScanPanel panel = new ScanPanel(mode, zones);
            panelRef[0] = panel;
            frame.add(panel);
            frame.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    robot.close();
                    if (recorder != null) {
                        recorder.close();
                        System.out.println("Saved " + recorder.count() + " messages to "
                                + recorder.folder().toAbsolutePath());
                    }
                    closed.countDown();
                }
            });
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            if (sim != null) SimViewer.open(sim, robot, robot::stop);
        });

        robot.addScanListener(scan -> {
            if (recorder != null) recorder.recordScan(scan);

            int nearest = scan.nearestIndex();
            Frame f = new Frame(scan.points(),
                    nearest >= 0 ? scan.ranges()[nearest] : Double.POSITIVE_INFINITY,
                    nearest >= 0 ? scan.angle(nearest) : 0.0,
                    scan.frameId(),
                    source,
                    recorder != null ? recorder.count() : -1,
                    display.update(scan));
            SwingUtilities.invokeLater(() -> panelRef[0].setFrame(f));
        });

        if (robot instanceof ReplayRobotIO replay) replay.start();
        if (sim != null) sim.start();

        closed.await();
    }

    /**
     * Where robot data comes from; each mode has a badge color shown in every window.
     */
    enum Mode {
        /**
         * The physical TurtleBot 4 over rosbridge.
         */
        REAL(new Color(200, 40, 40)),
        /**
         * The in-process Java simulator.
         */
        SIM(SimViewer.SIM_COLOR),
        /**
         * A recorded session file.
         */
        REPLAY(new Color(40, 90, 200));

        /**
         * Badge color for this mode.
         */
        final Color color;

        Mode(Color color) {
            this.color = color;
        }
    }

    /**
     * Command-line options for LiveScan.
     */
    private static final class Options {
        Mode mode = Mode.REAL;
        String endpoint = "ws://localhost:9090";
        String scanTopic = "/scan";
        String replay;
        double speed = 1.0;
        double lidarOffset;
        boolean loop;
        boolean record;

        /**
         * Parses the arguments, rejecting unknown flags and conflicting modes.
         *
         * @param args command-line arguments
         * @return parsed options
         * @throws IllegalArgumentException on invalid input
         */
        static Options parse(String[] args) {
            Options o = new Options();
            List<String> positional = new ArrayList<>();
            boolean real = false;
            boolean sim = false;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--record" -> o.record = true;
                    case "--loop" -> o.loop = true;
                    case "--real" -> real = true;
                    case "--sim" -> sim = true;
                    case "--replay" -> o.replay = requireValue(args, ++i, "--replay");
                    case "--speed" -> o.speed = Double.parseDouble(requireValue(args, ++i, "--speed"));
                    case "--lidar-offset" -> o.lidarOffset =
                            Double.parseDouble(requireValue(args, ++i, "--lidar-offset"));
                    default -> {
                        if (args[i].startsWith("--")) {
                            throw new IllegalArgumentException("Unknown option: " + args[i]);
                        }
                        positional.add(args[i]);
                    }
                }
            }
            boolean replay = o.replay != null;
            if ((real ? 1 : 0) + (sim ? 1 : 0) + (replay ? 1 : 0) > 1) {
                throw new IllegalArgumentException("Choose one mode: --real, --sim, or --replay");
            }
            if ((sim || replay) && !positional.isEmpty()) {
                throw new IllegalArgumentException("An endpoint only applies to --real mode");
            }
            if (sim) o.mode = Mode.SIM;
            else if (replay) o.mode = Mode.REPLAY;
            if (positional.size() > 0) o.endpoint = positional.get(0);
            if (positional.size() > 1) o.scanTopic = positional.get(1);
            return o;
        }

        /**
         * Returns the value following a flag, or fails if it is missing.
         */
        private static String requireValue(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException(flag + " needs a value");
            return args[index];
        }
    }

    /**
     * Everything the panel needs to draw one scan, built off the event thread.
     */
    private record Frame(List<Point2D.Double> points,
                         double nearestDist,
                         double nearestAngle,
                         String frameId,
                         String source,
                         long recorded,
                         CollisionDetector.Status zones) {
        /**
         * @return the frame shown before the first scan arrives
         */
        static Frame empty() {
            return new Frame(List.of(), Double.POSITIVE_INFINITY, 0.0, "", "waiting for scans…", -1,
                    CollisionDetector.Status.UNKNOWN);
        }
        /**
         * @return true if the scan had at least one valid return
         */
        boolean hasNearest() { return Double.isFinite(nearestDist); }
    }

    /**
     * Draws the latest {@link Frame}: range rings, zone wedges, points, nearest return and status
     * text.
     */
    private static final class ScanPanel extends JPanel {
        private static final double EXTENT = 4.0;
        private final Mode mode;
        private final CollisionDetector.Config zones;
        private volatile Frame frame = Frame.empty();

        ScanPanel(Mode mode, CollisionDetector.Config zones) {
            this.mode = mode;
            this.zones = zones;
            setPreferredSize(new Dimension(800, 800));
            setBackground(Color.WHITE);
        }

        /**
         * Replaces the displayed frame and schedules a repaint. Call on the event thread.
         */
        void setFrame(Frame f) {
            this.frame = f;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);

                Frame f = this.frame;
                int centerX = getWidth() / 2;
                int centerY = getHeight() / 2;
                double scale = Math.max(1.0,
                        (Math.min(getWidth(), getHeight()) - 100) / (2.0 * EXTENT));

                g.setColor(new Color(230, 230, 230));
                int meters = (int) Math.ceil(EXTENT);
                for (int meter = -meters; meter <= meters; meter++) {
                    int x = (int) Math.round(centerX + meter * scale);
                    int y = (int) Math.round(centerY - meter * scale);
                    g.drawLine(x, 35, x, getHeight() - 35);
                    g.drawLine(35, y, getWidth() - 35, y);
                }

                g.setColor(Color.GRAY);
                g.drawLine(35, centerY, getWidth() - 35, centerY);
                g.drawLine(centerX, 35, centerX, getHeight() - 35);
                g.drawString("+x", getWidth() - 30, centerY - 8);
                g.drawString("+y", centerX + 8, 30);

                drawZones(g, f.zones(), centerX, centerY, scale);

                g.setColor(new Color(25, 100, 190));
                for (Point2D.Double point : f.points()) {
                    int x = (int) Math.round(centerX + point.x * scale);
                    int y = (int) Math.round(centerY - point.y * scale);
                    g.fillOval(x - 2, y - 2, 4, 4);
                }

                String readout;
                if (f.hasNearest()) {
                    double nx = f.nearestDist() * Math.cos(f.nearestAngle());
                    double ny = f.nearestDist() * Math.sin(f.nearestAngle());
                    int px = (int) Math.round(centerX + nx * scale);
                    int py = (int) Math.round(centerY - ny * scale);
                    g.setColor(new Color(255, 140, 0));
                    g.drawLine(centerX, centerY, px, py);
                    g.fillOval(px - 5, py - 5, 10, 10);
                    readout = String.format("Nearest: %.2f m @ %+.0f°",
                            f.nearestDist(), Math.toDegrees(f.nearestAngle()));
                } else {
                    readout = "Nearest: n/a";
                }

                g.setColor(Color.RED);
                g.fillOval(centerX - 5, centerY - 5, 10, 10);

                g.setColor(Color.DARK_GRAY);
                g.drawString("Live scan | " + f.points().size() + " points | Grid: 1 m | "
                        + readout + " | Frame: " + f.frameId(), 15, 20);
                g.drawString(f.zones().summary(), 15, 38);
                g.drawString("Source: " + f.source(), 15, getHeight() - 12);
                SimViewer.drawBadge(g, mode.name(), mode.color, getWidth() - 12, 30);

                if (f.recorded() >= 0) {
                    g.setColor(Color.RED);
                    g.fillOval(getWidth() - 110, getHeight() - 24, 12, 12);
                    g.drawString("REC " + f.recorded(), getWidth() - 92, getHeight() - 13);
                }
            } finally {
                g.dispose();
            }
        }

        private void drawZones(Graphics2D g, CollisionDetector.Status status,
                               int centerX, int centerY, double scale) {
            double offsetDeg = Math.toDegrees(zones.lidarOffsetRad());
            double outer = (zones.robotRadius() + zones.slowClearance()) * scale;
            double stop = (zones.robotRadius() + zones.stopClearance()) * scale;
            double body = zones.robotRadius() * scale;

            for (CollisionDetector.Zone zone : CollisionDetector.Zone.values()) {
                Color c = switch (status.levels().isEmpty() ? CollisionDetector.Level.SAFE : status.level(zone)) {
                    case SAFE -> new Color(40, 170, 80, 45);
                    case SLOW -> new Color(240, 160, 0, 90);
                    case STOP -> new Color(220, 40, 40, 120);
                };
                g.setColor(c);
                g.fill(new Arc2D.Double(centerX - outer, centerY - outer, 2 * outer, 2 * outer,
                        zone.fromDeg - offsetDeg, zone.toDeg - zone.fromDeg, Arc2D.PIE));
            }

            g.setColor(new Color(220, 40, 40, 150));
            g.drawOval((int) Math.round(centerX - stop), (int) Math.round(centerY - stop),
                    (int) Math.round(2 * stop), (int) Math.round(2 * stop));
            g.setColor(new Color(90, 90, 90, 160));
            g.drawOval((int) Math.round(centerX - body), (int) Math.round(centerY - body),
                    (int) Math.round(2 * body), (int) Math.round(2 * body));
        }
    }
}

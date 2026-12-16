package examples;

import examples.robot.ReplayRobotIO;
import examples.robot.RobotIO;
import examples.robot.RosRobotIO;
import examples.robot.SessionRecorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Point2D;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import javax.swing.*;


/**
 * Live lidar visualizer with a nearest obstacle readout.
 *
 * Unlike ReadScan, which freezes a single frame, this example
 * keeps receiving scans and repaints on every one. It also reports
 * the closest valid return and its bearing, which is the trigger
 * signal a reactive obstacle-avoidance controller would act on.
 *
 * Scans come from any {@link RobotIO}: the live robot over rosbridge,
 * or a recorded session replayed from disk (no robot needed).
 *
 * USAGE (mvn exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="..."):
 *   [endpoint] [scanTopic] [--record]          live robot, defaults ws://localhost:9090 /scan
 *   --replay <folder|file> [--speed x] [--loop] play back a recording
 *
 * --record saves every scan to recordings/<timestamp>/session.jsonl.
 *
 * Bearing convention: 0 degrees is straight ahead of the scanner (+x),
 * positive is counter-clockwise toward +y (left).
 */
public class LiveScan {
    public static void main(String[] args) throws Exception {
        Options options = Options.parse(args);

        RobotIO robot;
        if (options.replay != null) {
            robot = new ReplayRobotIO(Path.of(options.replay), options.speed, options.loop);
        } else {
            // LiveScan never commands motion; the cmd_vel topic is unused here.
            robot = RosRobotIO.connect(options.endpoint, options.scanTopic, "/cmd_vel_unstamped");
        }

        SessionRecorder recorder = options.record ? new SessionRecorder(Path.of("recordings")) : null;
        if (recorder != null) System.out.println("Recording to " + recorder.folder().toAbsolutePath());

        CountDownLatch closed = new CountDownLatch(1);
        ScanPanel[] panelRef = new ScanPanel[1];
        String source = robot.describe();

        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame("Lidar — live");
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            ScanPanel panel = new ScanPanel();
            panelRef[0] = panel;
            frame.add(panel);
            frame.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    robot.close();
                    if (recorder != null) {
                        recorder.close();
                        System.out.println("Saved " + recorder.count() + " scans to "
                                + recorder.folder().toAbsolutePath());
                    }
                    closed.countDown();
                }
            });
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });

        robot.addScanListener(scan -> {
            if (recorder != null) recorder.recordScan(scan);

            int nearest = scan.nearestIndex();
            Frame f = new Frame(scan.points(),
                    nearest >= 0 ? scan.ranges()[nearest] : Double.POSITIVE_INFINITY,
                    nearest >= 0 ? scan.angle(nearest) : 0.0,
                    scan.frameId(),
                    source,
                    recorder != null ? recorder.count() : -1);
            SwingUtilities.invokeLater(() -> panelRef[0].setFrame(f));
        });

        if (robot instanceof ReplayRobotIO replay) replay.start();

        closed.await();
    }

    /** Command-line options. Positional arguments keep the original usage working. */
    private static final class Options {
        String endpoint = "ws://localhost:9090";
        String scanTopic = "/scan";
        String replay;
        double speed = 1.0;
        boolean loop;
        boolean record;

        static Options parse(String[] args) {
            Options o = new Options();
            List<String> positional = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--record" -> o.record = true;
                    case "--loop" -> o.loop = true;
                    case "--replay" -> o.replay = requireValue(args, ++i, "--replay");
                    case "--speed" -> o.speed = Double.parseDouble(requireValue(args, ++i, "--speed"));
                    default -> {
                        if (args[i].startsWith("--")) {
                            throw new IllegalArgumentException("Unknown option: " + args[i]);
                        }
                        positional.add(args[i]);
                    }
                }
            }
            if (positional.size() > 0) o.endpoint = positional.get(0);
            if (positional.size() > 1) o.scanTopic = positional.get(1);
            return o;
        }

        private static String requireValue(String[] args, int index, String flag) {
            if (index >= args.length) throw new IllegalArgumentException(flag + " needs a value");
            return args[index];
        }
    }

    /** Immutable snapshot of one scan, computed off the EDT. */
    private record Frame(List<Point2D.Double> points,
                         double nearestDist,
                         double nearestAngle,
                         String frameId,
                         String source,
                         long recorded) {
        static Frame empty() {
            return new Frame(List.of(), Double.POSITIVE_INFINITY, 0.0, "", "waiting for scans…", -1);
        }
        boolean hasNearest() { return Double.isFinite(nearestDist); }
    }

    private static final class ScanPanel extends JPanel {
        // Fixed view extent (meters) so the picture does not jitter frame to frame.
        private static final double EXTENT = 4.0;
        private volatile Frame frame = Frame.empty();

        ScanPanel() {
            setPreferredSize(new Dimension(800, 800));
            setBackground(Color.WHITE);
        }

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

                // Grid lines spaced one meter apart.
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

                // Scan points.
                g.setColor(new Color(25, 100, 190));
                for (Point2D.Double point : f.points()) {
                    int x = (int) Math.round(centerX + point.x * scale);
                    int y = (int) Math.round(centerY - point.y * scale);
                    g.fillOval(x - 2, y - 2, 4, 4);
                }

                // Nearest-obstacle marker + line.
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

                // Scanner origin.
                g.setColor(Color.RED);
                g.fillOval(centerX - 5, centerY - 5, 10, 10);

                g.setColor(Color.DARK_GRAY);
                g.drawString("Live scan | " + f.points().size() + " points | Grid: 1 m | "
                        + readout + " | Frame: " + f.frameId(), 15, 20);
                g.drawString("Source: " + f.source(), 15, getHeight() - 12);

                if (f.recorded() >= 0) {
                    g.setColor(Color.RED);
                    g.fillOval(getWidth() - 110, getHeight() - 24, 12, 12);
                    g.drawString("REC " + f.recorded(), getWidth() - 92, getHeight() - 13);
                }
            } finally {
                g.dispose();
            }
        }
    }
}

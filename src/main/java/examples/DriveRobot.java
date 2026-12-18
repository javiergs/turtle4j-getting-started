package examples;

import examples.robot.CollisionDetector;
import examples.robot.RobotIO;
import examples.robot.RosRobotIO;
import examples.robot.SafeRobotIO;
import examples.robot.SimRobotIO;
import examples.robot.SimWorld;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import javax.swing.*;

/**
 * Arrow-key driving for the simulator or the real robot, through the collision filter.
 * <p>
 * Usage: {@code --sim} or {@code --real [endpoint]}, plus optional {@code --scan <topic>},
 * {@code --cmd <topic>}, {@code --lidar-offset <deg>} and {@code --unsafe} (disables
 * {@link examples.robot.SafeRobotIO}). The window shows the zone levels and the requested versus
 * sent
 * velocity. Speeds are 0.25 m/s and 0.8 rad/s in SIM, 0.10 m/s and 0.5 rad/s on the real robot.
 */
public final class DriveRobot {
    private static final double SIM_LINEAR = 0.25;
    private static final double SIM_ANGULAR = 0.8;
    private static final double REAL_LINEAR = 0.10;
    private static final double REAL_ANGULAR = 0.5;

    private DriveRobot() { }

    /**
     * Opens the robot and the drive window, and blocks until the window is closed.
     *
     * @param args command-line options described in the class documentation
     * @throws Exception if the robot cannot be opened
     */
    public static void main(String[] args) throws Exception {
        Options o = Options.parse(args);

        SimRobotIO sim = o.mode == LiveScan.Mode.SIM ? new SimRobotIO(SimWorld.defaultRoom()) : null;
        RobotIO base = sim != null ? sim : RosRobotIO.connect(o.endpoint, o.scanTopic, o.cmdTopic);
        RobotIO driver = o.unsafe ? base : new SafeRobotIO(base,
                new CollisionDetector(CollisionDetector.Config.defaults().withLidarOffsetDegrees(o.lidarOffset)));

        double linear = sim != null ? SIM_LINEAR : REAL_LINEAR;
        double angular = sim != null ? SIM_ANGULAR : REAL_ANGULAR;
        System.out.println("Mode: " + o.mode + " — " + driver.describe()
                + (o.unsafe ? "  WARNING: safety filter disabled" : ""));

        CountDownLatch closed = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            openDrivePanel(o.mode, driver, linear, angular, () -> {
                driver.close();
                closed.countDown();
            });
            if (sim != null) SimViewer.open(sim, null, () -> { });
        });
        if (sim != null) sim.start();
        closed.await();
    }

    /**
     * Opens a drive window with key bindings for a robot.
     *
     * @param mode mode shown in the title and badge
     * @param driver robot to command
     * @param linear speed for the up and down keys, m/s
     * @param angular turn rate for the left and right keys, rad/s
     * @param onClose called after the window closes and the robot has been stopped
     * @return the visible frame
     */
    static JFrame openDrivePanel(LiveScan.Mode mode, RobotIO driver,
                                 double linear, double angular, Runnable onClose) {
        JFrame frame = new JFrame(mode + " — Drive (" + driver.describe() + ")");
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        DrivePanel panel = new DrivePanel(mode, driver);
        frame.add(panel);
        DriveKeys keys = new DriveKeys(panel, driver, linear, angular, panel::repaint);
        keys.attach(frame, onClose);
        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        keys.start();
        return frame;
    }

    /**
     * Reusable arrow-key teleoperation shared by DriveRobot, {@link SimViewer} and {@link
     * MapViewer}.
     * <p>
     * Tracks which arrow keys are held and sends a velocity every 50 ms while any are held, then a
     * single
     * stop when they are released. Space releases all keys. Losing window focus releases all keys,
     * and
     * closing the window stops the robot.
     */
    static final class DriveKeys {
        private final Set<String> held = new HashSet<>();
        private final RobotIO driver;
        private final Timer timer;
        private boolean wasMoving;

        /**
         * Installs the key bindings on a component.
         *
         * @param target component whose window receives the keys
         * @param driver robot to command
         * @param linear speed for up and down, m/s
         * @param angular turn rate for left and right, rad/s
         * @param afterTick called after every 50 ms tick, for example to repaint
         */
        DriveKeys(JComponent target, RobotIO driver, double linear, double angular, Runnable afterTick) {
            this.driver = driver;
            InputMap input = target.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
            ActionMap actions = target.getActionMap();
            for (String key : new String[] {"UP", "DOWN", "LEFT", "RIGHT"}) {
                input.put(KeyStroke.getKeyStroke("pressed " + key), "press-" + key);
                input.put(KeyStroke.getKeyStroke("released " + key), "release-" + key);
                actions.put("press-" + key, action(() -> held.add(key)));
                actions.put("release-" + key, action(() -> held.remove(key)));
            }
            input.put(KeyStroke.getKeyStroke("pressed SPACE"), "stop");
            actions.put("stop", action(held::clear));

            timer = new Timer(50, event -> {
                double v = (held.contains("UP") ? linear : 0) - (held.contains("DOWN") ? linear : 0);
                double w = (held.contains("LEFT") ? angular : 0) - (held.contains("RIGHT") ? angular : 0);
                boolean moving = v != 0 || w != 0;
                try {
                    if (moving) driver.setVelocity(v, w);
                    else if (wasMoving) driver.stop();
                } catch (RuntimeException ex) {
                    System.err.println("Velocity command failed: " + ex.getMessage());
                }
                wasMoving = moving;
                afterTick.run();
            });
        }

        /**
         * Hooks focus loss and window close to release keys and stop the robot.
         *
         * @param window window to watch
         * @param onClose called after the robot has been stopped on close
         */
        void attach(Window window, Runnable onClose) {
            window.addWindowListener(new WindowAdapter() {
                @Override public void windowDeactivated(WindowEvent event) {
                    held.clear();
                }

                @Override public void windowClosed(WindowEvent event) {
                    timer.stop();
                    try {
                        driver.stop();
                    } catch (RuntimeException ex) {
                        System.err.println("Stop failed: " + ex.getMessage());
                    }
                    onClose.run();
                }
            });
        }

        /**
         * Starts sending commands.
         */
        void start() {
            timer.start();
        }

        /**
         * Wraps a runnable as a Swing action.
         */
        private static AbstractAction action(Runnable body) {
            return new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    body.run();
                }
            };
        }
    }

    /**
     * Shows the mode, collision zones and the last filtered command.
     */
    private static final class DrivePanel extends JPanel {
        private final LiveScan.Mode mode;
        private final RobotIO driver;

        DrivePanel(LiveScan.Mode mode, RobotIO driver) {
            this.mode = mode;
            this.driver = driver;
            setPreferredSize(new Dimension(560, 230));
            setBackground(Color.WHITE);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                SimViewer.drawBadge(g, mode.name(), mode.color, getWidth() - 12, 10);

                g.setColor(Color.DARK_GRAY);
                g.setFont(g.getFont().deriveFont(Font.PLAIN, 15f));
                g.drawString("↑ forward   ↓ backward   ← left   → right   Space stop", 18, 30);
                g.drawString("Release keys or switch windows to stop.", 18, 54);

                if (driver instanceof SafeRobotIO safe) {
                    CollisionDetector.Status status = safe.status();
                    SafeRobotIO.Command c = safe.lastCommand();
                    g.drawString(status.summary(), 18, 100);
                    g.drawString(String.format("requested v=%+.2f w=%+.2f   sent v=%+.2f w=%+.2f",
                            c.requestedLinear(), c.requestedAngular(), c.sentLinear(), c.sentAngular()), 18, 128);
                    if (safe.isStale()) {
                        g.setColor(new Color(200, 40, 40));
                        g.drawString("NO LIDAR — motion blocked", 18, 160);
                    } else if (c.limited()) {
                        g.setColor(new Color(200, 110, 0));
                        g.drawString("Limited: " + c.reason(), 18, 160);
                    }
                } else {
                    g.setColor(new Color(200, 40, 40));
                    g.drawString("Safety filter OFF (--unsafe)", 18, 100);
                }
            } finally {
                g.dispose();
            }
        }
    }

    /**
     * Command-line options for DriveRobot.
     */
    private static final class Options {
        LiveScan.Mode mode;
        String endpoint = "ws://192.168.185.3:9090";
        String scanTopic = "/scan";
        String cmdTopic = "/cmd_vel_unstamped";
        double lidarOffset;
        boolean unsafe;

        /**
         * Parses the arguments; exactly one of {@code --sim} and {@code --real} is required.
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
                    case "--unsafe" -> o.unsafe = true;
                    case "--scan" -> o.scanTopic = value(args, ++i, "--scan");
                    case "--cmd" -> o.cmdTopic = value(args, ++i, "--cmd");
                    case "--lidar-offset" -> o.lidarOffset = Double.parseDouble(value(args, ++i, "--lidar-offset"));
                    default -> {
                        if (args[i].startsWith("--")) throw new IllegalArgumentException("Unknown option: " + args[i]);
                        positional.add(args[i]);
                    }
                }
            }
            if (sim == real) throw new IllegalArgumentException("Choose exactly one mode: --sim or --real");
            if (sim && !positional.isEmpty()) throw new IllegalArgumentException("An endpoint only applies to --real mode");
            if (!positional.isEmpty()) o.endpoint = positional.get(0);
            o.mode = sim ? LiveScan.Mode.SIM : LiveScan.Mode.REAL;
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

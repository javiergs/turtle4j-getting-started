/**
 * Lidar autonomy for the TurtleBot 4: recording and replay, simulation, collision avoidance,
 * scan-matching SLAM and frontier exploration, written in plain Java on top of turtle4j.
 *
 * <h2>Packages</h2>
 * <ul>
 * <li>{@link autonomy.io}: the {@link autonomy.io.RobotIO} interface, the real robot over rosbridge,
 * and session recording and replay.</li>
 * <li>{@link autonomy.sim}: a Java simulator of the robot, its lidar and drifting odometry.</li>
 * <li>{@link autonomy.safety}: collision zones and a velocity filter that slows or blocks unsafe
 * commands.</li>
 * <li>{@link autonomy.slam}: occupancy-grid mapping corrected by scan matching.</li>
 * <li>{@link autonomy.explore}: frontier detection, A* planning and the autonomous exploration
 * loop.</li>
 * <li>{@link autonomy.app}: the runnable programs LiveScan, DriveRobot, SimViewer and MapViewer.</li>
 * </ul>
 *
 * <h2>Modes</h2>
 * Everything is written against {@link autonomy.io.RobotIO}, so the same code runs on the real robot
 * (REAL), in the simulator (SIM), or on a recorded session (REPLAY).
 *
 * <h2>Data flow</h2>
 * {@code RobotIO -> SafeRobotIO -> (scan, odom) -> SlamMapper -> OccupancyGrid -> Explorer -> SafeRobotIO}
 */
package autonomy;

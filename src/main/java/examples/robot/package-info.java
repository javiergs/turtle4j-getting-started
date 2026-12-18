/**
 * Lidar autonomy stack for the TurtleBot 4: hardware abstraction, recording and replay, simulation,
 * collision avoidance, scan-matching SLAM and frontier exploration.
 *
 * <h2>Robot sources</h2>
 * Everything is written against {@link examples.robot.RobotIO}, so the same code runs in three modes:
 * <ul>
 * <li>REAL: {@link examples.robot.RosRobotIO} talks to the robot over rosbridge.</li>
 * <li>SIM: {@link examples.robot.SimRobotIO} simulates the robot, its lidar and drifting odometry in a
 * {@link examples.robot.SimWorld}.</li>
 * <li>REPLAY: {@link examples.robot.ReplayRobotIO} plays back a session saved by
 * {@link examples.robot.SessionRecorder}.</li>
 * </ul>
 *
 * <h2>Safety</h2>
 * {@link examples.robot.CollisionDetector} classifies four zones around the robot as SAFE, SLOW or STOP,
 * and {@link examples.robot.SafeRobotIO} filters velocity commands against them.
 *
 * <h2>Mapping and SLAM</h2>
 * {@link examples.robot.OccupancyGrid} accumulates scans into a log-odds map.
 * {@link examples.robot.ScanMatcher} aligns each scan with the map, and
 * {@link examples.robot.SlamMapper} uses those matches to correct odometry drift before adding the scan.
 *
 * <h2>Exploration</h2>
 * {@link examples.robot.Explorer} repeatedly picks a frontier from {@link examples.robot.FrontierFinder},
 * plans a path with {@link examples.robot.PathPlanner} and follows it until nothing unknown is reachable.
 *
 * <h2>Data flow</h2>
 * {@code RobotIO -> SafeRobotIO -> (scan, odom) -> SlamMapper -> OccupancyGrid -> Explorer -> SafeRobotIO}
 */
package examples.robot;

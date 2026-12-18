/**
 * Robot input and output. {@link autonomy.io.RobotIO} is the interface every other package uses for
 * scans, odometry and velocity commands. {@link autonomy.io.RosRobotIO} implements it for the real robot
 * over rosbridge. {@link autonomy.io.SessionRecorder} saves sessions as JSONL, and
 * {@link autonomy.io.ReplayRobotIO} plays them back with the original timing.
 */
package autonomy.io;

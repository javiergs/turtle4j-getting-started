/**
 * Collision avoidance. {@link autonomy.safety.CollisionDetector} rates four zones around the robot as
 * SAFE, SLOW or STOP from each scan. {@link autonomy.safety.SafeRobotIO} wraps any robot and filters its
 * velocity commands against those zones.
 */
package autonomy.safety;

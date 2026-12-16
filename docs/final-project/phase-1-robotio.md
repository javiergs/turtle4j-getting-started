# Phase 1 — RobotIO, recording, and replay

Application code talks to a `RobotIO` instead of rosbridge directly, so the same code runs on the TurtleBot 4, on a recorded session, or (Phase 2) on a Java simulator.

## Classes (`examples.robot`)

| Class | Role |
| --- | --- |
| `RobotIO` | Interface: `addScanListener`, `setVelocity(linear, angular)`, `stop`, `describe`, `close`. Nested `Scan` record mirrors `sensor_msgs/msg/LaserScan`; invalid beams are `NaN`. |
| `RosRobotIO` | Live robot over rosbridge. Velocity clamped to 0.3 m/s and 1.0 rad/s. Sends a stop on close only if it commanded motion. |
| `SessionRecorder` | Writes `recordings/<yyyy-MM-dd_HHmmss>/session.jsonl` on a background thread. |
| `ReplayRobotIO` | Plays a session back with original timing. Ignores velocity. |

Listeners run off the Swing EDT; use `SwingUtilities.invokeLater` for UI updates.

## Recording format

One JSON object per line:

```json
{"t_ms": 1796000000000, "topic": "/scan", "msg": { "header": {...}, "angle_min": -3.124, "angle_increment": 0.0087, "range_min": 0.15, "range_max": 12.0, "ranges": [0.52, null, ...] }}
```

`t_ms` is receive time, used for replay timing. `null` marks an invalid beam. The `topic` field leaves room for `/odom` later.

## Running LiveScan

```bash
# Live robot
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="ws://192.168.185.3:9090 /scan"

# Live robot, recording the session
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="ws://192.168.185.3:9090 /scan --record"

# Replay without a robot
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="--replay recordings/<session> --loop --speed 2"
```

## Notes

- The robot publishes 720 beams per scan in `rplidar_link`; about 540 are valid.
- LiveScan never publishes to the robot.
- Do not commit `recordings/`.

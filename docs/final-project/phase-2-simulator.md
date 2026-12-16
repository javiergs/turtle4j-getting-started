# Phase 2 — Java simulator

A pure-Java TurtleBot stand-in. No Docker, no ROS. Because it implements `RobotIO`, anything that runs in SIM runs on the real robot by switching the mode flag.

One limitation: the real robot's lidar may not have 0° pointing forward. CollisionDetector will take an angle offset (default 0),

## Modes

Every program states its mode in the window title and a colored badge.

| Mode | Flag | Badge | Source |
| --- | --- | --- | --- |
| REAL | `--real` or an endpoint | red | TurtleBot 4 over rosbridge |
| SIM | `--sim` | green | `SimRobotIO` in-process |
| REPLAY | `--replay <session>` | blue | A recorded session |

Combining modes is rejected.

## Classes

| Class | Role |
| --- | --- |
| `SimWorld` | Walls as line segments. Raycasts and collision checks. `defaultRoom()` is 6 × 4 m with an inner wall and two boxes. |
| `SimRobotIO` | Differential drive at 50 Hz, lidar at 10 Hz. Exposes `truePose()`, `lastScan()`, `isBumped()`. |
| `SimViewer` | Top-down world view with keyboard driving. |

## Matches the real robot

- 720 beams, same `angle_min`, `angle_increment`, `range_min/max`, frame `rplidar_link`
- Velocity caps 0.3 m/s and 1.0 rad/s (shared with `RosRobotIO`)
- Robot radius 0.17 m

## Differs from the real robot

- Range noise 1 cm, 3% random dropouts; real dropouts cluster on dark or distant surfaces
- Lidar 0° is robot forward; verify this on the real robot
- Stops if no command for 0.5 s
- Bumping blocks motion instead of pushing
- `truePose()` is perfect; real odometry drifts

## Running

```bash
# Sim lidar plus world view; drive with arrow keys in the world window
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="--sim"

# Record a simulated session
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="--sim --record"

# World view only
mvn compile exec:java -Dexec.mainClass=examples.SimViewer
```

`KeyboardControl` is unchanged and REAL only. `DriveRobot` (Phase 3) drives either mode.

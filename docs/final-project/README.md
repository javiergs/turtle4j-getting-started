# TurtleBot 4 Lidar Autonomy

## Abstract

This project turns a TurtleBot 4's 2D lidar into a complete autonomy pipeline written in plain Java on top of turtle4j and rosbridge. The robot can **record** its sensor data and **replay** it later, drive under a **collision filter**, build a map with **scan-matching SLAM**, and **explore** an unknown room on its own until nothing reachable is left unmapped.

Everything is written against one interface, `RobotIO`, so the same code runs in three modes: on the real robot (REAL), on a built-in Java simulator with realistic lidar noise and odometry drift (SIM), or on a recorded session (REPLAY). Algorithms are developed and measured in SIM, checked against real recordings in REPLAY, and then run on the robot unchanged.

The source is documented with Javadoc. All project code lives in `src/main/java/autonomy`, separate from the course examples in `examples`. Start with `autonomy/package-info.java` for the overview, then read each class's Javadoc. To add features, see [Extending the project](extending.md).

## Components

| Package | Classes | What it does |
| --- | --- | --- |
| `autonomy.io` | `RobotIO`, `RosRobotIO` | Scans, odometry and velocity commands behind one interface |
| `autonomy.io` | `SessionRecorder`, `ReplayRobotIO` | Save `/scan` and `/odom` to JSONL and play them back with the original timing |
| `autonomy.sim` | `SimWorld`, `SimRobotIO` | 2D walls, differential drive, 720-beam lidar, drifting odometry |
| `autonomy.safety` | `CollisionDetector`, `SafeRobotIO` | SAFE/SLOW/STOP per zone; slows or blocks unsafe commands |
| `autonomy.slam` | `OccupancyGrid`, `ScanMatcher`, `SlamMapper` | Log-odds map; each scan is aligned to the map to correct odometry drift |
| `autonomy.explore` | `FrontierFinder`, `PathPlanner`, `Explorer` | Pick a frontier, plan with A*, follow with pure pursuit, repeat |

Programs (`autonomy.app`):

| Program | Purpose |
| --- | --- |
| `LiveScan` | Live lidar view with collision zones; `--record` saves a session |
| `DriveRobot` | Arrow-key driving through the collision filter |
| `SimViewer` | Top-down view of the simulated world |
| `MapViewer` | Live map, SLAM trails and autonomous exploration (press **E**) |

## Running

Choose a mode with `--sim`, `--real [ws://host:9090]` or `--replay recordings/<session>`. On the TurtleBot 4 add `--lidar-offset 90`, because lidar angle 0 points to the robot's right.

```bash
mvn compile exec:java -Dexec.mainClass=autonomy.app.MapViewer -Dexec.args="--sim"
mvn compile exec:java -Dexec.mainClass=autonomy.app.LiveScan  -Dexec.args="--real ws://192.168.185.3:9090 --lidar-offset 90 --record"
mvn compile exec:java -Dexec.mainClass=autonomy.app.MapViewer -Dexec.args="--replay recordings/<session> --lidar-offset 90"
```

MapViewer keys: arrow keys drive, space stops, **C** clears the map, **E** starts or stops exploration (SIM and REAL only). `--no-match` turns off scan matching so you can compare it with odometry-only mapping.

Recordings go to `recordings/<yyyy-MM-dd_HHmmss>/session.jsonl`, one `{"t_ms", "topic", "msg"}` object per line. That folder is git-ignored.

## Testing

```bash
mvn test
```

There are 30 JUnit tests in `src/test/java/autonomy`, one class per package. They run in about two seconds and need no robot. CI runs them on every pull request.

| Test class | What it checks |
| --- | --- |
| `IoTest` | Scan and odometry JSON round trips, invalid beams, record then replay |
| `SafetyTest` | Zone angles, SAFE/SLOW/STOP thresholds, hysteresis, lidar offset, velocity filtering, stale-scan watchdog |
| `SlamTest` | Pose algebra, grid updates, scan matching, SLAM vs drifting odometry in a scripted SIM drive, and a real 53 s robot session (`src/test/resources/sessions`) |
| `ExploreTest` | Frontier detection and A* planning on hand-built maps |

The full exploration loop is not covered, because it runs in real time on its own thread.

## Results

| Test | Result |
| --- | --- |
| SLAM, SIM, 24 s drive | Odometry error about 0.13 m and 10°; scan-matched error 0.02–0.03 m; walls placed correctly went from about 50% to 100% |
| Exploration, SIM default room | Finished on its own in 52–62 s, about 99.8% of free space mapped, no bumps |
| SLAM, real robot recording (4 min) | 811 matches accepted, 0 rejected; visibly straighter map than `--no-match` |

## Limits

- The collision filter is a convenience, not a safety system. Supervise the robot.
- There is no loop closure, so long runs can still drift. Turning in place causes most of the matching error.
- Glass, mirrors, black surfaces and obstacles below the scan plane are poorly seen or missed.
- The lidar's 4 cm offset from the robot center is not modeled.

## Future work

1. Use bumper hazards (`/hazard_detection`), battery and dock topics, and read the lidar pose from `/tf_static`.
2. Save and load maps as PGM + YAML, the format ROS `map_server` uses.
3. Load simulator worlds from files and fit the lidar noise to real recordings.
4. Add the camera feed and marker-based loop closure.

`tb4_samples.txt` contains raw message samples captured from the robot's topics. Use it as a reference.

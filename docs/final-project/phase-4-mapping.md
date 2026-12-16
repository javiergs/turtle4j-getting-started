# Phase 4 — Odometry and occupancy-grid mapping

Each scan is placed into a shared map using the robot's odometry pose. This is mapping with known poses, not SLAM: it trusts `/odom`, so odometry drift smears the map. Phase 5 addresses that.

## Pose

`RobotIO.Pose(stampMillis, x, y, theta)` mirrors `nav_msgs/msg/Odometry`. Yaw comes from the orientation quaternion.

| Source | Where poses come from |
| --- | --- |
| REAL | `/odom`, subscribed only when something listens |
| SIM | Drifting odometry at 25 Hz, starting at (0, 0, 0) like the real robot. `trueRelativePose()` gives ground truth in the same frame. |
| REPLAY | `/odom` lines in the session file |

Sim odometry error: 1% distance scale, 3% turn scale, about 1.1° heading drift per meter, plus noise.

## OccupancyGrid

- 20 × 20 m, 5 cm cells, centered on the odom origin
- Log-odds per cell: cells along a beam get −0.40, the hit cell gets +0.85, clamped to ±4
- Beams shorter than the robot radius are ignored as self-hits
- Uses the same `--lidar-offset` as the collision detector

Shading: white = free, black = occupied, gray = unknown.

## MapViewer

```bash
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--sim"
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--real"
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--replay recordings/<session> --speed 4"
```

Arrow keys drive through `SafeRobotIO` (not in REPLAY). `C` clears the map. Blue is the odom pose and trail. In SIM, green is ground truth, with the drift shown on screen.

## Recording

`LiveScan --record` now saves `/odom` alongside `/scan`, so any session can be re-mapped later with `MapViewer --replay`.

## Results (SIM)

| Map built from | Wall cells within 10 cm of a real wall |
| --- | --- |
| Ground truth | 100% |
| Odometry after a 24 s drive (0.13 m, 10° drift) | about 50% |

A replayed session rebuilds the identical map (747 of 747 occupied cells).

## On the real robot

Check `/odom` is visible through rosbridge first: `ros2 topic list | grep odom`.

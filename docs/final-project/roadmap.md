# Roadmap — building on the final project

Phases 1–6 give a lidar pipeline (collision → mapping → scan matching → exploration) that runs in SIM, REAL and REPLAY and was verified on the real robot on 2026-12-17. This page lists what the robot offers and what to build next.

## The robot (captured 2026-12-17)

TurtleBot 4 Standard (has the `/hmi` display and buttons), ROS 2 Jazzy (services expose `get_type_description`, which Humble lacks). Everything below is reachable through rosbridge.

| Group | Topics / actions / services | Used today |
| --- | --- | --- |
| Lidar | `/scan` (7.4 Hz, 720 beams) | yes |
| Odometry | `/odom` (20 Hz), `/tf`, `/imu`, `/mouse`, `/wheel_status` | `/odom` |
| Geometry | `/tf_static` (base_link → rplidar_link), `/robot_description` | no |
| Drive | `/cmd_vel_unstamped` (Twist), `/cmd_vel` (TwistStamped) | unstamped |
| Safety | `/hazard_detection` (bump, cliff, wheel drop), `/e_stop` service | no |
| Power | `/battery_state`, `/dock_status`, `/dock` and `/undock` actions | no |
| Camera | `/oakd/rgb/preview/image_raw` (raw RGB only, no depth by default) | no |
| Robot UI | `/hmi/display/message`, `/hmi/buttons`, `/interface_buttons`, `/cmd_lightring`, `/cmd_audio` | no |
| Create 3 actions | `/drive_distance`, `/rotate_angle`, `/navigate_to_position`, `/wall_follow`, `/reset_pose` service | no |

The `/_do_not_use/*` actions are internal and should be ignored.

Create 3 topics reach the Pi through the `create3_repub` node. Its `robot_publishers` parameter forwards only `battery_state`, `dock_status`, `imu`, `interface_buttons`, `odom`, `tf`, `tf_static` and `wheel_status`. `/hazard_detection` is listed but has no publisher until it is added there.

## Lessons from the real robot

- Lidar 0° points to the robot's right: `--lidar-offset 90`. `/tf_static` confirms it: `rplidar_link` is yawed 90° and sits 4 cm behind the robot center (`x = -0.04`), which the code does not model yet.
- The tower standoffs are 0.10–0.13 m from the lidar, inside its 0.15 m `range_min`, so the robot never sees itself. Short returns in the recordings are people standing next to it.
- `/odom` counts from robot boot, not program start; MapViewer anchors the map at the first pose.
- Turning in place causes most scan-match error (doubled walls in `2026-12-17_093732`).

## Track 1 — Foundation (do first)

1. **More topics in `RobotIO`**: hazards, battery, dock status, IMU. Record and replay all of them; SIM emulates bumps from its walls.
2. **Real safety**: stop on `/hazard_detection` bumps, call `/e_stop` from the viewer.
3. **Lidar pose from `/tf_static`** (yaw and the 4 cm offset) instead of a flag.
4. **Behaviors**: an interface with `Explorer` as the first implementation, then GoTo (click on the map), ReturnToStart and Dock.
5. **Map save/load** as PGM + YAML, the format ROS `map_server` uses.
6. **Recording tests**: replay the sessions in `recordings/` and assert match counts and map quality, so changes can be checked without the robot.
7. **Robot feedback**: show state on `/hmi/display/message`, light ring for SAFE/SLOW/STOP, start exploring with an `/hmi/buttons` press.

## Track 2 — Simulation

1. Worlds loaded from a file (JSON walls or a floor-plan image).
2. A world built from a real recorded map, so the lab itself can be simulated.
3. Lidar noise fitted to the recordings: self-hits, dropouts, rotation smear.
4. Moving obstacles and multiple rooms with doors.
5. Simulated hazards, battery drain and a dock.

## Track 3 — Camera

1. Subscribe to `/oakd/rgb/preview/image_raw` through rosbridge with a throttle (a few Hz; raw frames are large) and show it in the viewer.
2. Record frames in sessions; `realsense_stream.jsonl` (synthetic RGB-D) can stand in for camera replay tests.
3. Color-target mission: explore until a colored object is seen, then drive to it.
4. AprilTag/ArUco markers as landmarks for loop closure, which removes long-run drift.

## Suggested order

Track 1 items 1–3, then 6 (tests protect everything after), then Track 2 items 1–2, then Track 3. Each item should fit in one small PR with a short doc in this folder.

# Phase 3 — Collision detection and safe driving

Every scan is split into zones, each zone gets a level, and a wrapper filters velocity commands against those levels. It works the same in SIM and REAL.

## Zones and levels

Angles are relative to robot forward, counter-clockwise positive.

| Zone | Range |
| --- | --- |
| FRONT | −30° to 30° |
| LEFT | 30° to 150° |
| BACK | 150° to 210° |
| RIGHT | −150° to −30° |

Clearance = range − robot radius (0.17 m). The smallest clearance in a zone sets its level:

| Level | Clearance | Effect on motion |
| --- | --- | --- |
| SAFE | ≥ 0.50 m | none |
| SLOW | 0.20–0.50 m | speed capped at 0.10 m/s toward that zone |
| STOP | < 0.20 m | no motion toward that zone |

A 5 cm hysteresis keeps levels from flickering. Returns closer than the robot radius are ignored as self-hits.

## Classes

| Class | Role |
| --- | --- |
| `CollisionDetector` | Scan → `Status` (level and clearance per zone). |
| `SafeRobotIO` | Wraps any `RobotIO`. FRONT gates forward, BACK gates reverse, turning is never blocked. No scan for 500 ms blocks motion and sends a stop. Reports requested vs sent velocity and the reason. |
| `DriveRobot` | Arrow-key driving. Requires `--sim` or `--real`. Safe by default; `--unsafe` disables the filter. |

## Running

```bash
# SIM: lidar with zone wedges plus world view, drive in the world window
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="--sim"

# SIM: drive panel plus view-only world
mvn compile exec:java -Dexec.mainClass=examples.DriveRobot -Dexec.args="--sim"

# REAL: two terminals
mvn compile exec:java -Dexec.mainClass=examples.LiveScan -Dexec.args="--real ws://192.168.185.3:9090"
mvn compile exec:java -Dexec.mainClass=examples.DriveRobot -Dexec.args="--real"
```

Real speeds are 0.10 m/s and 0.5 rad/s. Sim speeds are 0.25 m/s and 0.8 rad/s.

## Lidar offset (do this once on the real robot)

1. Place a box directly in front of the robot.
2. Run LiveScan in REAL mode and check that the box lands in the FRONT wedge.
3. If it does not, pass `--lidar-offset <degrees>` to both LiveScan and DriveRobot until it does.

## Limits

- The filter is a convenience, not a safety system. Stay supervised and keep the power button in reach.
- Zones see only what the lidar sees. Low or thin obstacles under the scan plane are missed; the Create 3 bumper is the backup.
- Tested in SIM: slows at ~0.5 m clearance, stops at ~0.2 m without touching the wall, recovers by reversing.

# Phase 6 — Autonomous frontier exploration

The robot maps an unknown space on its own: it drives to the edge of what it knows, looks, and repeats until nothing unknown is reachable.

## Loop (10 Hz)

1. **Frontiers.** Free cells touching unknown cells, grouped into clusters of at least 8 cells. Clusters within 0.45 m of the robot (its own unseen footprint) and blacklisted targets are skipped.
2. **Pick.** Sort by distance minus a small bonus for size. Try A* to up to 6 candidates; the first reachable one becomes the target.
3. **Plan.** A* on the map, 8-connected. Unknown cells are not traversable. Cells within 0.27 m of a wall are blocked; cells within 0.55 m cost extra, which keeps paths centered. The path is shortened with line-of-sight smoothing.
4. **Follow.** Pure pursuit with a 0.35 m lookahead. Turn in place when the heading error is over 35°. All commands go through `SafeRobotIO`.
5. **Recover.** Replan every 3 s as the map grows. If the target is blocked by FRONT STOP for 2 s, or there is no progress for 12 s, blacklist it, back up briefly, and pick another.
6. **Done.** Three plans in a row with no frontiers → stop.

Cell states: free if log-odds < −0.5, occupied if > 0.5, else unknown.

## Classes

| Class | Role |
| --- | --- |
| `FrontierFinder` | Map → frontier clusters with a reachable target cell each. |
| `PathPlanner` | Inflated A* plus smoothing on a map snapshot. |
| `Explorer` | The loop above. `start`, `stop`, `state`, `path`, `frontiers`, `target`. |

## Running

```bash
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--sim"
```

Press **E** to start or stop exploring. Cyan dots are frontiers, the dashed orange line is the planned path, and the orange ring is the target. Exploration speed is 0.22 m/s in SIM and 0.10 m/s in REAL. It is disabled in REPLAY and with `--unsafe`.

## Results (SIM, default room, no key presses)

| Seed | Result | Time | Free space mapped | Bumps | Final pose error |
| --- | --- | --- | --- | --- | --- |
| 5 | DONE | 62 s | 99.8% | 0 | 0.028 m |
| 11 | DONE | 52 s | 99.7% | 0 | 0.026 m |

Both runs reached the area behind the inner wall and finished on their own.

## On the real robot

- Start in a small, closed, supervised area. Exploration only ends when every reachable frontier is gone, so open doorways lead it onward.
- Glass, mirrors and black surfaces return poor lidar data and can create false frontiers or false walls.
- Press E again or close the window to stop. The safety filter still applies, but stay within reach of the robot.

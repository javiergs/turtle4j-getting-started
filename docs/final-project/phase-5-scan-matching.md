# Phase 5 — Scan matching (SLAM-lite)

Odometry drifts, so Phase 4 maps smear. Phase 5 aligns each new scan against the map built so far and corrects the pose before adding the scan. This is the "localization" half of SLAM done incrementally. There is no loop closure yet, so very long runs can still accumulate small errors.

## How it works

1. Guess the map pose: `correction ∘ odom`.
2. `ScanMatcher` scores candidate poses by how well the scan endpoints land on occupied cells. The map is blurred by one cell for a wider basin, and samples are bilinear.
3. Hill-climb over x, y and θ, coarse to fine: 10 cm / 4° halved four times to about 1 cm / 0.5°.
4. Reject jumps over 25 cm or 10°, or matches with fewer than 40 beams.
5. Update `correction = matched ∘ odom⁻¹` and integrate the scan at the matched pose.

The first 5 scans build an initial map without matching. Scans are not matched while the robot is stationary, to avoid creep.

## Classes

| Class | Role |
| --- | --- |
| `ScanMatcher` | Scan + map + guess → `Result(pose, score, accepted)`. Uses every 2nd beam. |
| `SlamMapper` | Owns the grid and the odom→map correction. `onPose(odom)`, `onScan(scan)`, `mapPose()`, `reset()`. |

## MapViewer

```bash
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--sim"
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--sim --no-match"
mvn compile exec:java -Dexec.mainClass=examples.MapViewer -Dexec.args="--replay recordings/<session>"
```

Blue = raw odom, purple = scan-matched, green = ground truth (SIM). The header shows matches accepted and rejected, plus the error vs truth for each path. `--no-match` reproduces Phase 4 for comparison.

## Results (SIM, same 24 s route)

| Seed | Odom error | Matched error | Map accuracy odom → matched |
| --- | --- | --- | --- |
| 3 | 0.127 m, 10.3° | 0.024 m, 0.3° | 50.5% → 100% |
| 7 | 0.129 m, 9.6° | 0.032 m, 0.1° | 51.7% → 100% |

About 1.7 ms per scan; no rejected matches.

## On the real robot

- Record once (`LiveScan --real --record`), then compare `MapViewer --replay` with and without `--no-match`.
- Long featureless corridors give the matcher little to lock onto along their length.
- For large spaces and loop closure, slam_toolbox on the robot is the robust option (Phase 7).

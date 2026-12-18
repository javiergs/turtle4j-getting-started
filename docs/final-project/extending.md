# Extending the project

## Rules

- All robot access goes through `RobotIO`. All motion goes through `SafeRobotIO`.
- Distances are in meters and angles in radians, counter-clockwise positive.
- Listeners run on background threads. Update Swing with `SwingUtilities.invokeLater`.
- Every class and method gets Javadoc. Don't use inline comments.
- Add a test in the matching package under `src/test/java/autonomy`, and run `mvn test`.

## Add a sensor topic

Example: `/battery_state`.

1. **`RobotIO`**: add `default void addBatteryListener(Consumer<JsonNode> listener) { }`. The empty default keeps the simulator and other sources compiling.
2. **`RosRobotIO`**: override it and subscribe the first time it is called, the same way `addPoseListener` does:
   ```java
   connection.subscribe("/battery_state", "sensor_msgs/msg/BatteryState", msg -> listeners.forEach(l -> l.accept(msg)));
   ```
3. **Record**: in `LiveScan`, call `recorder.record("/battery_state", System.currentTimeMillis(), msg)` from the listener.
4. **Replay**: in `ReplayRobotIO.playOnce`, add an `else if ("/battery_state".equals(topic))` branch that calls the listeners.

## Add a behavior

A behavior reads the map pose and sends velocity commands on a timer. Use `Explorer` as the template.

```java
public final class GoToPoint {
    public GoToPoint(RobotIO driver, SlamMapper mapper, OccupancyGrid grid, double gx, double gy) { ... }
    public void start() { ... }
    public void stop() { ... }
}
```

- Plan once with `new PathPlanner(grid, grid.snapshot(), 0.27, 0.55).plan(pose.x(), pose.y(), gx, gy)`.
- Every 100 ms, read `mapper.mapPose()` and steer toward the next waypoint with `driver.setVelocity(v, w)`.
- On `stop()` or arrival, call `driver.stop()`.
- To start it with a key, copy the `"explore"` key binding in `MapViewer.main`.

## Add a simulator world

Add a factory method to `SimWorld`:

```java
public static SimWorld hallway() {
    List<Line2D.Double> walls = new ArrayList<>();
    addBox(walls, -5.0, -0.75, 5.0, 0.75);
    return new SimWorld("hallway", walls, -4.5, 0.0, 0.0);
}
```

Then replace `SimWorld.defaultRoom()` with it in the app you are running.

## Write a test

- **Simulated data:** don't start `SimRobotIO` in a test, because it runs in real time on a thread. Build scans directly by copying `SlamTest.simScan(world, pose, new Random(seed))`, so the result is the same every run.
- **Real data:** put a gzipped session in `src/test/resources/sessions/` and read it the way `SlamTest.realRecordingMatchesCleanly` does.
- **Velocity commands:** copy the fake `RobotIO` from `SafetyTest.FakeRobot`, wrap it, then check the last velocity it received.

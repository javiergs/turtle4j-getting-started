# Getting Started

[![Java 21+](https://img.shields.io/badge/Java-21%2B-blue)](https://adoptium.net/temurin/releases/?version=21)
[![API version 1.1.0](https://img.shields.io/badge/API-1.1.0-green)](https://central.sonatype.com/artifact/com.javiergs/turtle4j/1.1.0)
[![Java CI](https://github.com/javiergs/turtle4j-getting-started/actions/workflows/java-ci.yml/badge.svg?branch=main)](https://github.com/javiergs/turtle4j-getting-started/actions/workflows/java-ci.yml)
[![Development Javadoc](https://img.shields.io/badge/docs-development%20Javadoc-blue)](https://javiergs.github.io/turtle4j-getting-started/javadoc/development/)

Turtle4J is a Java 21 library for communicating with ROS 2 systems through a rosbridge WebSocket connection. It supports topic publishing, subscriptions, and runtime discovery of advertised ROS 2 interfaces.

This repository provides four complementary resources: a **Docker-based simulator** for experimenting without physical hardware, an introduction to **ROS 2 fundamentals**, the **turtle4j Java library** for communicating with ROS 2 systems, and **turtle4j-mqtt-bridge** for connecting MQTT applications to ROS 2.

![Architecture](assets/turtle4j-architecture.png)

## 1. Need a ROS 2 simulator?

The **Turtlesim Docker Environment** provides Ubuntu 22.04, ROS 2 Humble, Turtlesim 2D, rosbridge, a browser-accessible Linux desktop, and turtle4j-mqtt-bridge for MQTT communication. You do not need a physical robot or a separate ROS 2 installation.

**Docker package:**

```text
ghcr.io/javiergs/turtlesim-docker-environment:latest
```

**[Set up the Docker simulator](docker/README.md)**

Turtlesim is a simple 2D teaching simulator, not a full TurtleBot 4 simulator. You can later connect to a physical ROS 2 robot instead.

## 2. Want to learn ROS 2?

Learn about **nodes, topics, and messages**, and practice ROS 2 terminal commands for discovering, publishing, and subscribing to topics.

**[Learn ROS 2 fundamentals](docs/ros2-basics.md)**

## 3. Want to develop Java applications?

**turtle4j** is a Java library for communicating with ROS 2 systems through **rosbridge WebSockets** or **MQTT**. MQTT communication with ROS 2 requires an MQTT-to-ROS 2 bridge, such as **turtle4j-mqtt-bridge**. Start by connecting to Turtlesim, then adapt your application to the topics and capabilities of a physical robot such as TurtleBot 4.

**Maven dependency:**

```xml
<dependency>
    <groupId>com.javiergs</groupId>
    <artifactId>turtle4j</artifactId>
    <version>1.1.0</version>
</dependency>
```

**[Get started with the Turtle4J Java library](docs/getting-started.md)**

For runnable code, see the [Java examples](docs/examples.md), [API overview](docs/api-reference.md), and [Turtle4J development Javadoc](https://javiergs.github.io/turtle4j-getting-started/javadoc/development/).

## 4. Need MQTT communication with ROS 2?

**turtle4j** supports MQTT publishing and subscribing, but ROS 2 nodes cannot directly receive messages from an MQTT broker. **turtle4j-mqtt-bridge** connects these systems through rosbridge, forwarding MQTT commands to simulated Turtlesim and publishing ROS 2 telemetry to MQTT subscribers.

**[Learn about turtle4j-mqtt-bridge and MQTT](docs/turtlebridge.md)**

The bridge is included in the [Turtlesim Docker environment](docker/README.md), so no additional installation is required when using the simulator.

It is also available as a [standalone Java 21 executable (v0.1.0)](https://github.com/javiergs/turtle4j-getting-started/releases/tag/bridge-v0.1.0). The standalone application is designed to run on Java 21-compatible systems, including Linux ARM64 devices such as the Raspberry Pi used by TurtleBot 4. You can follow the [standalone installation and verification guide](docs/turtlebridge-installation.md) to test the executable on your device.

**Current status.** The standalone v0.1.0 JAR ran directly on a physical TurtleBot 4 Raspberry Pi (ARM64 `aarch64`, Ubuntu 24.04.4 LTS, OpenJDK 21, ROS 2 Jazzy). It forwarded `/battery_state` (`sensor_msgs/msg/BatteryState`) through local rosbridge to a remote MQTT subscriber. Odometry, LiDAR, and IMU forwarding remain unvalidated. Use only `ros_to_mqtt` mappings on physical robots. Physical-robot `mqtt_to_ros` mappings are prohibited. The v0.1.0 command path is limited to simulated Turtlesim.

## Final project: TurtleBot 4 lidar autonomy

Recording and replay, a Java simulator, collision avoidance, scan-matching SLAM and frontier exploration for the TurtleBot 4. **[Project overview](docs/final-project/README.md)**

## Additional resources

- [Physical TurtleBot 4 setup](docs/turtlebot4-setup.md)
- [ROS 2 runtime discovery](docs/ros2-discovery.md)
- [Developing new functionality with Turtle4J](docs/extending-turtle4j.md)
- [MQTT publish/subscribe examples](docs/mqtt-example.md)

## Feedback

[Open an issue](https://github.com/javiergs/turtle4j-getting-started/issues/new/choose) to report an example bug, suggest a feature, or flag unclear documentation.

For bugs, include the example or guide section, the command you ran, and what you expected and observed. Include your operating system and Java and Maven versions when relevant. For integration problems, include your ROS 2 distribution and the simulator or hardware you used.

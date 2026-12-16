package examples.robot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public interface RobotIO extends AutoCloseable {

    void addScanListener(Consumer<Scan> listener);

    void setVelocity(double linear, double angular);

    default void stop() {
        setVelocity(0.0, 0.0);
    }

    String describe();

    @Override
    void close();

    record Scan(long stampMillis,
                String frameId,
                double angleMin,
                double angleIncrement,
                double rangeMin,
                double rangeMax,
                double[] ranges) {

        public double angle(int i) {
            return angleMin + i * angleIncrement;
        }

        public boolean isValid(int i) {
            double d = ranges[i];
            return Double.isFinite(d) && d >= rangeMin && d <= rangeMax;
        }

        public List<Point2D.Double> points() {
            List<Point2D.Double> points = new ArrayList<>(ranges.length);
            for (int i = 0; i < ranges.length; i++) {
                if (!isValid(i)) continue;
                double a = angle(i);
                points.add(new Point2D.Double(ranges[i] * Math.cos(a), ranges[i] * Math.sin(a)));
            }
            return points;
        }

        public int nearestIndex() {
            int best = -1;
            for (int i = 0; i < ranges.length; i++) {
                if (isValid(i) && (best < 0 || ranges[i] < ranges[best])) best = i;
            }
            return best;
        }

        public static Scan fromJson(JsonNode msg) {
            JsonNode stamp = msg.path("header").path("stamp");
            long millis = stamp.path("sec").asLong() * 1000L
                    + stamp.path("nanosec").asLong() / 1_000_000L;

            JsonNode array = msg.path("ranges");
            double[] ranges = new double[array.size()];
            for (int i = 0; i < ranges.length; i++) {
                JsonNode sample = array.get(i);
                ranges[i] = sample.isNumber() ? sample.asDouble() : Double.NaN;
            }

            return new Scan(millis,
                    msg.path("header").path("frame_id").asText(""),
                    msg.path("angle_min").asDouble(),
                    msg.path("angle_increment").asDouble(),
                    msg.path("range_min").asDouble(),
                    msg.path("range_max").asDouble(),
                    ranges);
        }

        public ObjectNode toJson() {
            JsonNodeFactory f = JsonNodeFactory.instance;
            ObjectNode msg = f.objectNode();

            ObjectNode header = msg.putObject("header");
            ObjectNode stamp = header.putObject("stamp");
            stamp.put("sec", Math.floorDiv(stampMillis, 1000L));
            stamp.put("nanosec", Math.floorMod(stampMillis, 1000L) * 1_000_000L);
            header.put("frame_id", frameId);

            msg.put("angle_min", angleMin);
            msg.put("angle_max", angle(Math.max(0, ranges.length - 1)));
            msg.put("angle_increment", angleIncrement);
            msg.put("range_min", rangeMin);
            msg.put("range_max", rangeMax);

            ArrayNode array = msg.putArray("ranges");
            for (double d : ranges) {
                if (Double.isFinite(d)) array.add(d); else array.addNull();
            }
            return msg;
        }
    }
}

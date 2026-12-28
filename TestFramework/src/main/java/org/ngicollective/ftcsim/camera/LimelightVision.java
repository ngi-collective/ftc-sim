package org.ngicollective.ftcsim.camera;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import org.ngicollective.ftcsim.sim.Pose2d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * What a Limelight 3A's AprilTag pipeline reports about a scene, as the JSON its {@code /results}
 * address returns.
 *
 * <p>Computed from the field's geometry rather than by running a detector over a drawn picture: a
 * Limelight's detector runs inside the Limelight, so none of it is the team's code to test.</p>
 *
 * <h2>Conventions, and where they come from</h2>
 *
 * <p>The keys are from Limelight's JSON results specification. Its prose and its sample output
 * disagree in two places, and the sample is followed because it came from a camera:</p>
 *
 * <ul>
 *   <li>{@code ty} is positive <em>up</em>. The table says down, but every sample target below the
 *       middle of the frame has a negative {@code ty}.</li>
 *   <li>Target space has z pointing <em>into</em> the tag. The text says out, but the sample's
 *       camera is at negative z in it.</li>
 * </ul>
 *
 * <p>The sample's {@code t6t_cs} and {@code t6c_ts} are each other's inverse exactly when the three
 * angles are read as {@code Rz * Ry * Rx}, so that is the order used. Camera, target and per-tag
 * robot space are all x right, y down, z forward. {@code ta} is a percentage at the top level and a
 * fraction per tag.</p>
 *
 * <h2>Field position</h2>
 *
 * <p>{@code botpose} only uses tags in the uploaded field map, as on the real camera. No map is
 * loaded to begin with: BioBuzz's tags ride on HIVEs that tip, so they have no fixed place to map.
 * A map that disagrees with the field gives the wrong position, as it would in a match.</p>
 *
 * <p>FTC's field frame is this project's turned a quarter turn: red is at -Y there and -X here.</p>
 *
 * <p>The noise, the smallest tag that can be read and the steepest angle are estimates, not
 * measurements of a real camera.</p>
 */
public final class LimelightVision {

    /** The 3A's horizontal field of view, from Limelight's product page. */
    public static final double HORIZONTAL_FOV_DEGREES = 54.5;

    /** The 3A's vertical field of view, from the same page. */
    public static final double VERTICAL_FOV_DEGREES = 42.0;

    private static final double MIN_TAG_PIXELS = 20.0;
    private static final double MIN_FACING = Math.cos(Math.toRadians(75.0));
    private static final double CORNER_NOISE_PIXELS = 0.2;

    /** This project's field frame, seen from FTC's. */
    private static final Rigid FTC_FROM_FIELD = Rigid.of(0, 0, 0, 0, 0, Math.PI / 2.0);

    /** Whether something solid stands between the lens and a point on the field. */
    public interface Obstruction {
        boolean blocks(Vec3 lens, Vec3 target);
    }

    /** The lens of a Limelight 3A at a frame size. */
    public static CameraIntrinsics lens(int width, int height) {
        return CameraIntrinsics.of(width, height,
                (width / 2.0) / Math.tan(Math.toRadians(HORIZONTAL_FOV_DEGREES) / 2.0),
                (height / 2.0) / Math.tan(Math.toRadians(VERTICAL_FOV_DEGREES) / 2.0),
                width / 2.0, height / 2.0);
    }

    private final double cornerNoise;
    // Seeded, so the same run sees the same noise.
    private final Random random = new Random(3);
    private volatile Map<Integer, Rigid> fieldMap = Collections.emptyMap();

    public LimelightVision() {
        this(CORNER_NOISE_PIXELS);
    }

    /** With a chosen amount of noise; zero reports the geometry exactly, for tests. */
    public LimelightVision(double cornerNoisePixels) {
        this.cornerNoise = cornerNoisePixels;
    }

    /** Replaces the field map with one in Limelight's {@code .fmap} format. */
    public void loadFieldMap(String json) {
        Map<Integer, Rigid> loaded = new LinkedHashMap<>();
        for (JsonElement element
                : new JsonParser().parse(json).getAsJsonObject().getAsJsonArray("fiducials")) {
            JsonObject tag = element.getAsJsonObject();
            JsonArray numbers = tag.getAsJsonArray("transform");
            double[] transform = new double[16];
            for (int i = 0; i < transform.length; i++) {
                transform[i] = numbers.get(i).getAsDouble();
            }
            loaded.put(tag.get("id").getAsInt(), Rigid.ofRowMajor(transform));
        }
        fieldMap = loaded;
    }

    /**
     * One frame's results. The caller adds what is about the camera rather than the picture: the
     * pipeline, the frame number, the timestamp and the latencies.
     *
     * @param yawDegrees the heading the OpMode last sent for MegaTag2, or null if it never has
     */
    public JsonObject look(SimulatedScene scene, SimulatedCamera camera, Pose2d robotPose,
                           Obstruction obstruction, Double yawDegrees) {
        CameraView view = camera.viewFrom(robotPose);
        List<Sighting> sightings = new ArrayList<>();
        for (TagCluster cluster : scene.clusters()) {
            for (FieldTag tag : cluster.tags()) {
                Sighting sighting = sight(view, tag, obstruction);
                if (sighting != null) {
                    sightings.add(sighting);
                }
            }
        }
        // Largest first: that is the target the top-level tx, ty and ta describe.
        Collections.sort(sightings, (a, b) -> Double.compare(b.area, a.area));

        Rigid robotFromCamera = imageFrame(Pose3d.facingForward(Vec3.ZERO)).inverse()
                .then(imageFrame(camera.mount()));
        Rigid chassisFromCamera = imageFrame(camera.mount());

        JsonObject results = new JsonObject();
        for (String empty : new String[] {
                "Barcode", "Classifier", "Detector", "Retro", "PythonOut"}) {
            results.add(empty, new JsonArray());
        }
        JsonArray fiducials = new JsonArray();
        BotPose megaTag1 = new BotPose();
        BotPose megaTag2 = new BotPose();
        Map<Integer, Rigid> map = fieldMap;
        for (Sighting seen : sightings) {
            JsonObject entry = seen.toJson();
            entry.add("t6t_cs", array(seen.cameraFromTag.toArray()));
            entry.add("t6c_ts", array(seen.cameraFromTag.inverse().toArray()));
            Rigid robotFromTag = robotFromCamera.then(seen.cameraFromTag);
            entry.add("t6t_rs", array(robotFromTag.toArray()));
            entry.add("t6r_ts", array(robotFromTag.inverse().toArray()));

            Rigid mapped = map.get(seen.id);
            double[] onField = new double[6];
            if (mapped != null) {
                // A map's tag frame is x out of the face, y to the tag's left, z up.
                Rigid chassisFromTag = chassisFromCamera.then(seen.cameraFromTag).then(FACE);
                Rigid pose = mapped.then(chassisFromTag.inverse());
                onField = pose.toArray();
                megaTag1.add(pose, seen);
                if (yawDegrees != null) {
                    Rigid level = Rigid.of(0, 0, 0, 0, 0, Math.toRadians(yawDegrees));
                    Rigid reach = level.then(chassisFromTag);
                    megaTag2.add(Rigid.of(mapped.x() - reach.x(), mapped.y() - reach.y(),
                            mapped.z() - reach.z(), 0, 0, Math.toRadians(yawDegrees)), seen);
                }
            }
            entry.add("t6r_fs", array(onField));
            fiducials.add(entry);
        }
        results.add("Fiducial", fiducials);

        Sighting target = sightings.isEmpty() ? null : sightings.get(0);
        results.addProperty("v", target == null ? 0 : 1);
        results.addProperty("tx", target == null ? 0.0 : target.tx);
        results.addProperty("ty", target == null ? 0.0 : target.ty);
        results.addProperty("txnc", target == null ? 0.0 : target.tx);
        results.addProperty("tync", target == null ? 0.0 : target.ty);
        results.addProperty("ta", target == null ? 0.0 : target.area * 100.0);

        results.add("botpose", array(megaTag1.average()));
        results.add("botpose_orb", array(megaTag2.average()));
        results.add("stdev_mt1", array(megaTag1.deviation(cornerNoise)));
        results.add("stdev_mt2", array(megaTag2.deviation(cornerNoise)));
        megaTag1.describe(results);

        // This one key really is in Limelight's documented robot space: y is to the right.
        Vec3 at = camera.mount().position();
        results.add("t6c_rs", array(new double[] {at.x(), -at.y(), at.z(),
                Math.toDegrees(camera.mount().roll()), Math.toDegrees(camera.mount().pitch()),
                Math.toDegrees(camera.mount().yaw())}));
        return results;
    }

    /** Where the robot is in FTC's field frame, as a perfect {@code botpose} would put it. */
    public static double[] ftcPose(Pose2d robot) {
        return FTC_FROM_FIELD.then(
                Rigid.of(robot.x(), robot.y(), 0, 0, 0, robot.heading())).toArray();
    }

    /** A tag's row-major transform in FTC's field frame, as a field map would list it. */
    public static double[] ftcTransform(FieldTag tag) {
        Pose3d pose = tag.pose();
        Rigid at = FTC_FROM_FIELD.then(
                Rigid.ofAxes(pose.position(), pose.forward(), pose.left(), pose.up()));
        Rigid x = at.then(Rigid.of(1, 0, 0, 0, 0, 0));
        Rigid y = at.then(Rigid.of(0, 1, 0, 0, 0, 0));
        Rigid z = at.then(Rigid.of(0, 0, 1, 0, 0, 0));
        return new double[] {
                x.x() - at.x(), y.x() - at.x(), z.x() - at.x(), at.x(),
                x.y() - at.y(), y.y() - at.y(), z.y() - at.y(), at.y(),
                x.z() - at.z(), y.z() - at.z(), z.z() - at.z(), at.z(),
                0, 0, 0, 1};
    }

    /** From a tag's image-style axes (right, down, in) to a field map's (out, left, up). */
    private static final Rigid FACE = Rigid.ofAxes(Vec3.ZERO,
            new Vec3(0, 0, -1), new Vec3(1, 0, 0), new Vec3(0, -1, 0));

    /** A camera's or robot's frame as x right, y down, z forward. */
    private static Rigid imageFrame(Pose3d pose) {
        return Rigid.ofAxes(pose.position(), pose.left().scaled(-1.0), pose.up().scaled(-1.0),
                pose.forward());
    }

    private Sighting sight(CameraView view, FieldTag tag, Obstruction obstruction) {
        TagQuad quad = view.project(tag);
        if (!quad.isVisible()) {
            return null;
        }
        CameraIntrinsics lens = view.intrinsics();
        Pixel[] corners = quad.corners();
        double shortest = Double.MAX_VALUE;
        double doubleArea = 0.0;
        for (int i = 0; i < corners.length; i++) {
            Pixel corner = corners[i];
            Pixel next = corners[(i + 1) % corners.length];
            if (corner.x() < 0 || corner.y() < 0
                    || corner.x() > lens.width() || corner.y() > lens.height()) {
                return null;
            }
            shortest = Math.min(shortest,
                    Math.hypot(next.x() - corner.x(), next.y() - corner.y()));
            doubleArea += corner.x() * next.y() - next.x() * corner.y();
        }
        Vec3 centre = tag.pose().position();
        Vec3 toLens = view.pose().position().minus(centre);
        if (shortest < MIN_TAG_PIXELS
                || toLens.dot(tag.visibleNormal()) / toLens.length() < MIN_FACING
                || obstruction.blocks(view.pose().position(), centre)) {
            return null;
        }

        // Noise in the corners becomes noise in the pose, and matters more the smaller the tag is.
        double side = Math.sqrt(Math.abs(doubleArea) / 2.0);
        double relative = cornerNoise / side;
        Rigid exact = imageFrame(view.pose()).inverse().then(Rigid.ofAxes(centre,
                tag.pose().left(), tag.pose().up().scaled(-1.0), tag.pose().forward().scaled(-1.0)));
        double depth = exact.z() * (1.0 + gaussian(relative));
        double x = depth * (exact.x() / exact.z() + gaussian(cornerNoise / 2.0) / lens.focalX());
        double y = depth * (exact.y() / exact.z() + gaussian(cornerNoise / 2.0) / lens.focalY());
        Rigid wobble = Rigid.of(0, 0, 0,
                gaussian(3.0 * relative), gaussian(3.0 * relative), gaussian(relative));
        Rigid turned = exact.then(wobble);
        Rigid measured = Rigid.of(x, y, depth, Math.toRadians(turned.rxDegrees()),
                Math.toRadians(turned.ryDegrees()), Math.toRadians(turned.rzDegrees()));

        return new Sighting(tag.id(), measured, corners, lens,
                Math.abs(doubleArea) / 2.0 / ((double) lens.width() * lens.height()), relative);
    }

    private double gaussian(double deviation) {
        return deviation == 0.0 ? 0.0 : random.nextGaussian() * deviation;
    }

    private static JsonArray array(double[] values) {
        JsonArray array = new JsonArray();
        for (double value : values) {
            array.add(new JsonPrimitive(value));
        }
        return array;
    }

    /** One tag, as measured. */
    private static final class Sighting {

        final int id;
        final Rigid cameraFromTag;
        final Pixel[] corners;
        final double area;
        final double relativeNoise;
        final double tx;
        final double ty;
        final double pixelX;
        final double pixelY;

        Sighting(int id, Rigid cameraFromTag, Pixel[] corners, CameraIntrinsics lens, double area,
                 double relativeNoise) {
            this.id = id;
            this.cameraFromTag = cameraFromTag;
            this.corners = corners;
            this.area = area;
            this.relativeNoise = relativeNoise;
            double right = cameraFromTag.x() / cameraFromTag.z();
            double down = cameraFromTag.y() / cameraFromTag.z();
            this.tx = Math.toDegrees(Math.atan(right));
            this.ty = -Math.toDegrees(Math.atan(down));
            this.pixelX = lens.centreX() + right * lens.focalX();
            this.pixelY = lens.centreY() + down * lens.focalY();
        }

        double distance() {
            return Math.sqrt(cameraFromTag.x() * cameraFromTag.x()
                    + cameraFromTag.y() * cameraFromTag.y()
                    + cameraFromTag.z() * cameraFromTag.z());
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("fID", id);
            json.addProperty("fam", "36H11C");
            JsonArray points = new JsonArray();
            for (Pixel corner : corners) {
                points.add(array(new double[] {corner.x(), corner.y()}));
            }
            json.add("pts", points);
            json.addProperty("ta", area);
            json.addProperty("tx", tx);
            json.addProperty("ty", ty);
            json.addProperty("tx_nocross", tx);
            json.addProperty("ty_nocross", ty);
            json.addProperty("txp", pixelX);
            json.addProperty("typ", pixelY);
            return json;
        }
    }

    /** The robot's position on the field, averaged over the mapped tags in view by their size. */
    private static final class BotPose {

        private final List<Sighting> tags = new ArrayList<>();
        private final double[] sum = new double[5];
        private double sin;
        private double cos;
        private double weight;

        void add(Rigid pose, Sighting seen) {
            double[] values = pose.toArray();
            tags.add(seen);
            weight += seen.area;
            for (int i = 0; i < sum.length; i++) {
                sum[i] += values[i] * seen.area;
            }
            sin += Math.sin(Math.toRadians(values[5])) * seen.area;
            cos += Math.cos(Math.toRadians(values[5])) * seen.area;
        }

        double[] average() {
            if (tags.isEmpty()) {
                return new double[6];
            }
            return new double[] {sum[0] / weight, sum[1] / weight, sum[2] / weight,
                    sum[3] / weight, sum[4] / weight, Math.toDegrees(Math.atan2(sin, cos))};
        }

        double[] deviation(double cornerNoise) {
            if (tags.isEmpty() || cornerNoise == 0.0) {
                return new double[6];
            }
            double metres = 0.0;
            double relative = 0.0;
            for (Sighting tag : tags) {
                metres += tag.distance() * tag.relativeNoise;
                relative += tag.relativeNoise;
            }
            double shrink = tags.size() * Math.sqrt(tags.size());
            double degrees = Math.toDegrees(3.0 * relative / shrink);
            return new double[] {metres / shrink, metres / shrink, metres / shrink,
                    degrees, degrees, degrees};
        }

        void describe(JsonObject results) {
            double distance = 0.0;
            double area = 0.0;
            double span = 0.0;
            for (Sighting tag : tags) {
                distance += tag.distance();
                area += tag.area * 100.0;
                for (Sighting other : tags) {
                    span = Math.max(span, Math.sqrt(
                            Math.pow(tag.cameraFromTag.x() - other.cameraFromTag.x(), 2)
                                    + Math.pow(tag.cameraFromTag.y() - other.cameraFromTag.y(), 2)
                                    + Math.pow(tag.cameraFromTag.z() - other.cameraFromTag.z(), 2)));
                }
            }
            int count = Math.max(1, tags.size());
            results.addProperty("botpose_tagcount", tags.size());
            results.addProperty("botpose_span", span);
            results.addProperty("botpose_avgdist", distance / count);
            results.addProperty("botpose_avgarea", area / count);
        }
    }
}

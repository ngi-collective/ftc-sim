package org.ngicollective.ftcsim.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.jupiter.api.Test;
import org.ngicollective.ftcsim.sim.Pose2d;

import java.util.Collections;

/** The arithmetic behind a simulated Limelight's results, with the noise turned off. */
class LimelightVisionTest {

    private static final double SIZE = 0.2;
    private static final LimelightVision.Obstruction CLEAR = (lens, target) -> false;

    private static SimulatedScene tagAt(Pose3d pose) {
        return SimulatedScene.of(new TagCluster("T", pose, Collections.singletonList(
                new TagCluster.Member(7, 0, 0, 0, SIZE))));
    }

    private static SimulatedCamera camera(Pose3d mount) {
        return new SimulatedCamera("limelight", LimelightVision.lens(640, 480), mount);
    }

    private static double at(JsonObject json, String key, int index) {
        return json.getAsJsonArray(key).get(index).getAsDouble();
    }

    private static JsonObject only(JsonObject results) {
        JsonArray fiducials = results.getAsJsonArray("Fiducial");
        assertEquals(1, fiducials.size());
        return fiducials.get(0).getAsJsonObject();
    }

    private static JsonObject look(LimelightVision vision, SimulatedScene scene,
                                   SimulatedCamera camera, Pose2d robot, Double yaw) {
        return vision.look(scene, camera, robot, CLEAR, yaw);
    }

    @Test
    void aTagUpAndToTheRightHasPositiveTxAndTy() {
        // Two metres ahead, half a metre to the robot's right, 0.4 m above the lens, facing back.
        SimulatedScene scene = tagAt(Pose3d.ofDegrees(new Vec3(2.0, -0.5, 0.7), 180, 0, 0));
        JsonObject results = look(new LimelightVision(0), scene,
                camera(Pose3d.facingForward(new Vec3(0, 0, 0.3))), Pose2d.ORIGIN, null);
        JsonObject tag = only(results);

        assertEquals(1, results.get("v").getAsInt());
        assertEquals(Math.toDegrees(Math.atan(0.25)), results.get("tx").getAsDouble(), 1e-6);
        assertEquals(Math.toDegrees(Math.atan(0.2)), results.get("ty").getAsDouble(), 1e-6);
        // Camera space: right, down, out.
        assertEquals(0.5, at(tag, "t6t_cs", 0), 1e-9);
        assertEquals(-0.4, at(tag, "t6t_cs", 1), 1e-9);
        assertEquals(2.0, at(tag, "t6t_cs", 2), 1e-9);
        for (int angle = 3; angle < 6; angle++) {
            assertEquals(0.0, at(tag, "t6t_cs", angle), 1e-9);
        }
        // Seen from the tag, the camera is in front of it, which is negative z.
        assertEquals(-2.0, at(tag, "t6c_ts", 2), 1e-9);
        // From the robot's own origin on the floor.
        assertEquals(-0.7, at(tag, "t6t_rs", 1), 1e-9);
    }

    @Test
    void thePixelsAgreeWithTheRendererThroughATiltedMount() {
        Pose3d mount = Pose3d.ofDegrees(new Vec3(0.16, 0.05, 0.2), 12, 30, 5);
        Pose2d robot = new Pose2d(-0.4, 0.3, Math.toRadians(25));
        Pose3d plate = Pose3d.ofDegrees(new Vec3(1.2, 1.3, 1.1), 215, -35, 8);
        SimulatedCamera camera = camera(mount);

        JsonObject tag = only(look(new LimelightVision(0), tagAt(plate), camera, robot, null));

        Pixel centre = camera.viewFrom(robot).project(plate.position());
        assertEquals(centre.x(), tag.get("txp").getAsDouble(), 1e-6);
        assertEquals(centre.y(), tag.get("typ").getAsDouble(), 1e-6);
        double range = camera.viewFrom(robot).pose().position().minus(plate.position()).length();
        assertEquals(range, Math.sqrt(Math.pow(at(tag, "t6t_cs", 0), 2)
                + Math.pow(at(tag, "t6t_cs", 1), 2) + Math.pow(at(tag, "t6t_cs", 2), 2)), 1e-9);
    }

    @Test
    void theAngleOrderIsTheOneInLimelightsOwnSample() {
        // From the AprilTag example in Limelight's JSON results specification.
        double[] targetInCamera = {-0.09991902572799474, -0.1234042720218289, 2.5218203039582496,
                4.278368708252767, 5.508508005282244, -4.1112864453027775};
        double[] cameraInTarget = {0.33247368976801916, -0.05672695778305914, -2.5042031405987144,
                -4.680849607956358, -5.171154989721864, 4.528697946312339};

        double[] inverted = Rigid.of(targetInCamera[0], targetInCamera[1], targetInCamera[2],
                Math.toRadians(targetInCamera[3]), Math.toRadians(targetInCamera[4]),
                Math.toRadians(targetInCamera[5])).inverse().toArray();

        for (int i = 0; i < 6; i++) {
            assertEquals(cameraInTarget[i], inverted[i], 1e-4, "element " + i);
        }
    }

    @Test
    void ftcsFieldFrameHasRedAtNegativeY() {
        // Red is at -X in this project. Facing blue is +X here, which is 90 degrees in FTC's frame.
        double[] red = LimelightVision.ftcPose(new Pose2d(-1.5, 0.2, 0.0));
        assertEquals(-0.2, red[0], 1e-9);
        assertEquals(-1.5, red[1], 1e-9);
        assertEquals(90.0, red[5], 1e-9);
    }

    @Test
    void aMappedTagLocatesTheRobotBothWays() {
        Pose3d plate = Pose3d.ofDegrees(new Vec3(1.2, 1.3, 1.1), 215, -35, 8);
        SimulatedScene scene = tagAt(plate);
        SimulatedCamera camera = camera(Pose3d.ofDegrees(new Vec3(0.16, 0.05, 0.2), 12, 30, 5));
        Pose2d robot = new Pose2d(-0.4, 0.3, Math.toRadians(25));
        LimelightVision vision = new LimelightVision(0);

        JsonObject unmapped = look(vision, scene, camera, robot, null);
        assertEquals(1, unmapped.get("v").getAsInt());
        assertEquals(0, unmapped.get("botpose_tagcount").getAsInt());

        vision.loadFieldMap("{\"type\":\"ftc\",\"fiducials\":[{\"id\":7,\"transform\":"
                + java.util.Arrays.toString(
                        LimelightVision.ftcTransform(scene.clusters().get(0).tags().get(0)))
                + "}]}");
        // -0.3, -0.4 and 115 degrees, worked out by hand from the quarter turn.
        double[] expected = {-0.3, -0.4, 0.0, 0.0, 0.0, 115.0};
        JsonObject mapped = look(vision, scene, camera, robot, 115.0);
        assertEquals(1, mapped.get("botpose_tagcount").getAsInt());
        for (int i = 0; i < 6; i++) {
            assertEquals(expected[i], at(mapped, "botpose", i), 1e-6, "botpose " + i);
            assertEquals(expected[i], at(mapped, "botpose_orb", i), 1e-6, "botpose_orb " + i);
        }
    }

    @Test
    void tagsThatCannotBeReadAreNotReported() {
        SimulatedCamera camera = camera(Pose3d.facingForward(new Vec3(0, 0, 0.3)));
        LimelightVision vision = new LimelightVision(0);
        SimulatedScene ahead = tagAt(Pose3d.ofDegrees(new Vec3(2, 0, 0.3), 180, 0, 0));
        assertEquals(1, look(vision, ahead, camera, Pose2d.ORIGIN, null).get("v").getAsInt());

        assertEquals(0, vision.look(ahead, camera, Pose2d.ORIGIN, (lens, target) -> true, null)
                .get("v").getAsInt(), "something in the way");
        assertEquals(0, look(vision, tagAt(Pose3d.facingForward(new Vec3(2, 0, 0.3))), camera,
                Pose2d.ORIGIN, null).get("v").getAsInt(), "facing away");
        assertEquals(0, look(vision, tagAt(Pose3d.ofDegrees(new Vec3(2, 0, 0.3), 100, 0, 0)),
                camera, Pose2d.ORIGIN, null).get("v").getAsInt(), "nearly edge-on");
        assertEquals(0, look(vision, tagAt(Pose3d.ofDegrees(new Vec3(9, 0, 0.3), 180, 0, 0)),
                camera, Pose2d.ORIGIN, null).get("v").getAsInt(), "too far");
        assertEquals(0, look(vision, tagAt(Pose3d.ofDegrees(new Vec3(2, 1.5, 0.3), 180, 0, 0)),
                camera, Pose2d.ORIGIN, null).get("v").getAsInt(), "out of frame");
    }

    @Test
    void theNoiseIsSmallAndRepeats() {
        SimulatedScene scene = tagAt(Pose3d.ofDegrees(new Vec3(2, 0, 0.3), 180, 0, 0));
        SimulatedCamera camera = camera(Pose3d.facingForward(new Vec3(0, 0, 0.3)));
        LimelightVision first = new LimelightVision();
        LimelightVision second = new LimelightVision();
        boolean moved = false;
        for (int i = 0; i < 50; i++) {
            double range = at(only(look(first, scene, camera, Pose2d.ORIGIN, null)), "t6t_cs", 2);
            assertEquals(range, at(only(look(second, scene, camera, Pose2d.ORIGIN, null)),
                    "t6t_cs", 2));
            assertEquals(2.0, range, 0.05);
            moved |= Math.abs(range - 2.0) > 1e-4;
        }
        assertTrue(moved);
    }
}

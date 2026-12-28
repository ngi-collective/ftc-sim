package org.firstinspires.ftc.teamcode.simulated;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.qualcomm.hardware.limelightvision.LLFieldMap;
import com.qualcomm.hardware.limelightvision.LLResult;
import com.qualcomm.hardware.limelightvision.LLResultTypes;
import com.qualcomm.hardware.limelightvision.Limelight3A;

import org.firstinspires.ftc.robotcore.external.navigation.AngleUnit;
import org.firstinspires.ftc.robotcore.external.navigation.DistanceUnit;
import org.firstinspires.ftc.robotcore.external.navigation.Pose3D;
import org.firstinspires.ftc.teamcode.SensorLimelight3A;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ngicollective.ftcsim.camera.FieldTag;
import org.ngicollective.ftcsim.camera.LimelightVision;
import org.ngicollective.ftcsim.camera.SceneFrameSource;
import org.ngicollective.ftcsim.camera.TagCluster;
import org.ngicollective.ftcsim.hardware.FakeHardwareMap;
import org.ngicollective.ftcsim.harness.LinearOpModeHarness;
import org.ngicollective.ftcsim.harness.OpModeHarness;
import org.ngicollective.ftcsim.sim.Pose2d;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * The SDK's own {@code Limelight3A} against the simulated one: its polling thread, its HTTP and its
 * JSON parsing, all unmodified.
 *
 * <p>Robolectric is here for {@code org.json}, which the SDK's parser uses and a plain JVM only has
 * stubs of.</p>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LimelightAcceptanceTest {

    /** Beneath the red HIVE, where the camera test also stands, looking up at a raised CELL. */
    private static final Pose2d UNDER_RED = new Pose2d(-0.324, -0.85, Math.toRadians(90.0));

    private static FakeHardwareMap robotAt(Pose2d pose) {
        FakeHardwareMap hardware = new ExampleRobot().create();
        hardware.drive().setPose(pose);
        return hardware;
    }

    private static LLResult resultAfter(FakeHardwareMap hardware, Limelight3A limelight)
            throws InterruptedException {
        for (int i = 0; i < 5; i++) {
            hardware.advance(0.02);
        }
        assertTrue("the SDK should collect the newest frame",
                hardware.limelight("limelight").awaitPoll(3000));
        return limelight.getLatestResult();
    }

    private static TreeSet<Integer> ids(LLResult result) {
        TreeSet<Integer> ids = new TreeSet<>();
        for (LLResultTypes.FiducialResult tag : result.getFiducialResults()) {
            ids.add(tag.getFiducialId());
        }
        return ids;
    }

    @Test
    public void theStockSampleSeesTheRedHivesTags() throws Exception {
        FakeHardwareMap hardware = robotAt(UNDER_RED);
        LinearOpModeHarness harness = OpModeHarness.forLinear(new SensorLimelight3A(), hardware);
        harness.launch();
        harness.pressStart();

        List<String> tags = new ArrayList<>();
        for (int tick = 0; tick < 300 && tags.isEmpty(); tick++) {
            harness.advance(0.02);
            Thread.sleep(10);
            for (String line : harness.lastTelemetry()) {
                if (line.contains("Fiducial")) {
                    tags.add(line);
                }
            }
        }
        harness.pressStop();
        harness.awaitCompletion(5000);

        System.out.println("limelight sample: " + tags);
        assertFalse("the sample reported no tags", tags.isEmpty());
        for (String line : tags) {
            int id = Integer.parseInt(line.replaceAll(".*ID: (\\d+).*", "$1"));
            assertTrue("expected one of the red HIVE's tags: " + line, id >= 30 && id <= 37);
        }
    }

    @Test
    public void theDriversCallsReachTheCamera() throws Exception {
        FakeHardwareMap hardware = robotAt(UNDER_RED);
        Limelight3A limelight = hardware.get(Limelight3A.class, "limelight");
        assertTrue(limelight.pipelineSwitch(3));
        assertFalse("there is no pipeline 12", limelight.pipelineSwitch(12));
        limelight.start();

        LLResult result = resultAfter(hardware, limelight);
        assertTrue(limelight.isConnected());
        assertTrue(result.isValid());
        assertEquals(3, result.getPipelineIndex());
        assertEquals(3, limelight.getStatus().getPipelineIndex());
        assertEquals(0, result.getBotposeTagCount());
        assertFalse("snapshots are not simulated", limelight.captureSnapshot("x"));
        limelight.stop();
    }

    @Test
    public void anUploadedFieldMapLocatesTheRobot() throws Exception {
        FakeHardwareMap hardware = robotAt(UNDER_RED);
        List<LLFieldMap.Fiducial> tags = new ArrayList<>();
        SceneFrameSource field = (SceneFrameSource) hardware.webcam("Webcam 1").frameSource();
        for (TagCluster cluster : field.scene().clusters()) {
            for (FieldTag tag : cluster.tags()) {
                List<Double> transform = new ArrayList<>();
                for (double value : LimelightVision.ftcTransform(tag)) {
                    transform.add(value);
                }
                tags.add(new LLFieldMap.Fiducial(tag.id(), tag.sizeMetres() * 1000,
                        "apriltag3_36h11_classic", transform, true));
            }
        }
        Limelight3A limelight = hardware.get(Limelight3A.class, "limelight");
        assertTrue(limelight.uploadFieldmap(new LLFieldMap(tags, "ftc"), null));
        assertTrue(limelight.updateRobotOrientation(180.0));
        limelight.start();

        LLResult result = resultAfter(hardware, limelight);
        assertTrue(result.getBotposeTagCount() > 0);
        // (-0.324, -0.85) facing +Y here is (0.85, -0.324) facing -X in FTC's frame.
        Pose3D[] poses = {result.getBotpose(), result.getBotpose_MT2()};
        for (Pose3D pose : poses) {
            assertNotNull(pose);
            assertEquals(0.85, pose.getPosition().toUnit(DistanceUnit.METER).x, 0.1);
            assertEquals(-0.324, pose.getPosition().toUnit(DistanceUnit.METER).y, 0.1);
            assertEquals(180.0,
                    Math.abs(pose.getOrientation().getYaw(AngleUnit.DEGREES)), 5.0);
        }
        limelight.stop();
    }

    @Test
    public void aNewRobotTakesOverFromTheOldOne() throws Exception {
        FakeHardwareMap first = robotAt(UNDER_RED);
        Limelight3A old = first.get(Limelight3A.class, "limelight");
        old.start();
        assertFalse(ids(resultAfter(first, old)).isEmpty());

        // In the red corner facing the wall, where there is nothing to see.
        FakeHardwareMap second = robotAt(new Pose2d(-1.2, -1.2, Math.toRadians(180.0)));
        Limelight3A current = second.get(Limelight3A.class, "limelight");
        assertFalse("the old robot's driver should stop polling", old.isRunning());
        current.start();
        LLResult result = resultAfter(second, current);
        assertTrue(current.isConnected());
        assertFalse(result.isValid());
        current.stop();
    }
}

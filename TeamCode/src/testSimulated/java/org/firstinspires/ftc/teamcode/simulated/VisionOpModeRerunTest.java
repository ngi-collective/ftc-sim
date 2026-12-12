package org.firstinspires.ftc.teamcode.simulated;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;

import org.firstinspires.ftc.robotcore.external.hardware.camera.WebcamName;
import org.firstinspires.ftc.teamcode.ConceptAprilTagEasy;
import org.firstinspires.ftc.vision.VisionPortal;
import org.firstinspires.ftc.vision.apriltag.AprilTagProcessor;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.ngicollective.ftcsim.app.PlainJvmVision;
import org.ngicollective.ftcsim.dashboard.LocalDashboardBackend;
import org.ngicollective.ftcsim.dashboard.OpModeEntry;
import org.ngicollective.ftcsim.dashboard.protocol.OpModeInfo;
import org.ngicollective.ftcsim.dashboard.protocol.OpModeStatus;
import org.ngicollective.ftcsim.dashboard.protocol.TelemetryFrame;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * A vision OpMode can be run, stopped and run again in one dashboard session.
 *
 * <p>It could not. The second INIT ended at once in STOPPED with
 * {@code OpenCvCameraException: Viewport container specified by user is not empty!}, because the
 * first run's LiveView viewport was still in the container. Two things were missing, and each test
 * here fails without its half:</p>
 * <ul>
 *   <li>EasyOpenCV removes the viewport in {@code cleanupForClosingCamera()}, which every real
 *       camera calls from {@code closeCameraDevice()} and the simulated one did not. An OpMode
 *       that calls {@code visionPortal.close()}, as the stock sample does, still leaked it.</li>
 *   <li>An OpMode that never closes its portal relies on the SDK's post-stop notification to do
 *       it, and the plain-JVM stand-in for {@code OpModeManagerImpl} never sent one.</li>
 * </ul>
 *
 * <p>Driven through {@link LocalDashboardBackend}, the object behind the dashboard's INIT, START
 * and STOP buttons, with the Robolectric main looper pumped on this thread the way
 * {@code DashboardHost} pumps it in a real session.</p>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VisionOpModeRerunTest {

    private static final String NAME = ConceptAprilTagEasy.class.getName();

    private final AtomicReference<TelemetryFrame> telemetry = new AtomicReference<>();

    private LocalDashboardBackend backend;

    @After
    public void tearDown() {
        if (backend != null) {
            backend.close();
        }
    }

    @Test
    public void aVisionOpModeRunsTwiceInOneSession() throws Exception {
        PlainJvmVision.start();
        OpModeInfo info = new OpModeInfo("Concept: AprilTag Easy", "Concept", "TeleOp", NAME);
        backend = new LocalDashboardBackend(new ExampleRobot(),
                Collections.singletonList(new OpModeEntry(info, ConceptAprilTagEasy::new)));
        backend.subscribeTelemetry(telemetry::set);

        for (int run = 1; run <= 2; run++) {
            runOnce(run);
        }
    }

    /**
     * The same, for an OpMode that never closes its portal. On a robot the SDK closes it for
     * the OpMode when it stops, so plenty of student code never does, and the dashboard has to
     * do the SDK's part.
     */
    @Test
    public void aVisionOpModeThatNeverClosesItsPortalRunsTwiceInOneSession() throws Exception {
        PlainJvmVision.start();
        String name = LeavesPortalOpen.class.getName();
        OpModeInfo info = new OpModeInfo("Leaves Portal Open", "", "TeleOp", name);
        backend = new LocalDashboardBackend(new ExampleRobot(),
                Collections.singletonList(new OpModeEntry(info, LeavesPortalOpen::new)));
        backend.subscribeTelemetry(telemetry::set);

        for (int run = 1; run <= 2; run++) {
            runOnce(run, name);
        }
    }

    /**
     * A run that ends because the OpMode threw, rather than because anyone pressed STOP, still
     * releases its camera. The dashboard drops an iterative OpMode that throws out of
     * {@code loop()} without calling its {@code stop()}, and it used to skip the post-stop
     * notification with it, so the crashed run's portal kept its LiveView container and the next
     * vision OpMode failed INIT until the JVM restarted.
     */
    @Test
    public void aVisionOpModeRunsAfterAnIterativeVisionOpModeCrashes() throws Exception {
        PlainJvmVision.start();
        String crasher = CrashesInLoop.class.getName();
        backend = new LocalDashboardBackend(new ExampleRobot(), Arrays.asList(
                new OpModeEntry(new OpModeInfo("Crashes In Loop", "", "TeleOp", crasher),
                        CrashesInLoop::new),
                new OpModeEntry(new OpModeInfo("Concept: AprilTag Easy", "Concept", "TeleOp", NAME),
                        ConceptAprilTagEasy::new)));
        backend.subscribeTelemetry(telemetry::set);

        for (int crash = 1; crash <= 2; crash++) {
            backend.initOpMode(crasher);
            assertNull("crash run " + crash + " failed during INIT", backend.status().failure);
            backend.start();
            pumpUntil(() -> backend.status().state == OpModeStatus.State.STOPPED,
                    "crash run " + crash + ": the throw in loop() never ended the run");
            String failure = backend.status().failure;
            if (failure == null || !failure.contains(CrashesInLoop.MESSAGE)) {
                fail("crash run " + crash + " should have stopped on its own throw, not: " + failure);
            }
            // Let the portal's close thread and the viewport removal it posts run.
            pumpFor(300);
        }

        for (int run = 1; run <= 2; run++) {
            runOnce(run);
        }
    }

    /** Builds a portal it never closes in init(), then throws on the first loop(). */
    public static class CrashesInLoop extends OpMode {
        static final String MESSAGE = "boom from CrashesInLoop";

        @Override
        public void init() {
            VisionPortal.easyCreateWithDefaults(hardwareMap.get(WebcamName.class, "Webcam 1"),
                    AprilTagProcessor.easyCreateWithDefaults());
        }

        @Override
        public void loop() {
            throw new IllegalStateException(MESSAGE);
        }
    }

    /** ConceptAprilTagEasy without the close(): the shape of most team code. */
    public static class LeavesPortalOpen extends LinearOpMode {
        @Override
        public void runOpMode() {
            VisionPortal.easyCreateWithDefaults(hardwareMap.get(WebcamName.class, "Webcam 1"),
                    AprilTagProcessor.easyCreateWithDefaults());
            telemetry.addData(">", "Touch START to start OpMode");
            telemetry.update();
            waitForStart();
            while (opModeIsActive()) {
                sleep(20);
            }
        }
    }

    private void runOnce(int run) throws InterruptedException {
        runOnce(run, NAME);
    }

    private void runOnce(int run, String name) throws InterruptedException {
        telemetry.set(null);
        backend.initOpMode(name);
        // The sample prints this only once its VisionPortal has been built, which is where the
        // viewport is attached and where the second run used to die.
        pumpUntil(() -> showing("Touch START") || backend.status().failure != null
                        || backend.status().state == OpModeStatus.State.STOPPED,
                "run " + run + ": the OpMode never finished INIT");
        assertNull("run " + run + " failed during INIT", backend.status().failure);
        assertEquals("run " + run + " should be in INIT",
                OpModeStatus.State.INIT, backend.status().state);

        backend.start();
        pumpFor(500);
        assertNull("run " + run + " failed while running", backend.status().failure);
        assertEquals("run " + run + " should be running",
                OpModeStatus.State.RUNNING, backend.status().state);

        backend.stop();
        // Let the portal's close thread and the viewport removal it posts to the UI thread run.
        pumpFor(300);
        assertNull("run " + run + " failed on STOP", backend.status().failure);
    }

    private boolean showing(String text) {
        TelemetryFrame frame = telemetry.get();
        if (frame == null) {
            return false;
        }
        List<String> lines = frame.lines;
        for (String line : lines) {
            if (line.contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static void pumpFor(long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            PlainJvmVision.pump();
            Thread.sleep(5);
        }
    }

    private static void pumpUntil(BooleanSupplier condition, String message)
            throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end) {
            PlainJvmVision.pump();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        fail(message);
    }
}

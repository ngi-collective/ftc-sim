package org.ngicollective.ftcsim.hardware;

import org.junit.jupiter.api.Test;
import org.ngicollective.ftcsim.camera.FrameSource;
import org.ngicollective.ftcsim.camera.SyntheticFrame;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * That a simulated camera's frames are paced by simulated time, not by the host.
 *
 * <p>This is what makes a vision run repeatable. Run the same scenario twice and the camera
 * delivers frames at the same simulated instants both times; a camera paced off the wall clock
 * would hand a slow machine fewer frames and quietly change what an OpMode saw.</p>
 */
class FakeWebcamTest {

    /** Counts renders; the pixels are irrelevant to pacing. */
    private static final class CountingSource implements FrameSource {

        private int renders;

        @Override
        public void render(SyntheticFrame frame) {
            renders++;
        }
    }

    private static FakeHardwareMap mapWithCamera(FrameSource source, double fps) {
        return FakeHardwareMap.builder().addWebcam("Webcam 1", source, fps).build();
    }

    @Test
    void aStreamingCameraDeliversItsFrameRatePerSimulatedSecond() {
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        List<Long> timestamps = new ArrayList<>();
        webcam.setFrameListener(timestamps::add);
        webcam.state().setStreaming(true);

        hardware.advance(1.0);

        assertEquals(30, timestamps.size(), "one simulated second at 30 fps is 30 frames");
        assertEquals(30, webcam.state().framesDelivered());
    }

    @Test
    void theFrameCountDoesNotDependOnHowTheTimeIsDividedUp() {
        // Fifty ticks of a 50 Hz loop or one big step: the camera owes the same frames either way.
        // Accumulating a remainder per tick rather than rounding is what makes this true.
        CountingSource fine = new CountingSource();
        FakeHardwareMap fineMap = mapWithCamera(fine, 30.0);
        fineMap.webcam("Webcam 1").state().setStreaming(true);
        fineMap.webcam("Webcam 1").setFrameListener(timestamp -> { });

        for (int tick = 0; tick < 50; tick++) {
            fineMap.advance(0.02);
        }

        CountingSource coarse = new CountingSource();
        FakeHardwareMap coarseMap = mapWithCamera(coarse, 30.0);
        coarseMap.webcam("Webcam 1").state().setStreaming(true);
        coarseMap.webcam("Webcam 1").setFrameListener(timestamp -> { });

        coarseMap.advance(1.0);

        assertEquals(coarseMap.webcam("Webcam 1").state().framesDelivered(),
                fineMap.webcam("Webcam 1").state().framesDelivered());
    }

    @Test
    void framesAreStampedWithSimulatedTime() {
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 10.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        List<Long> timestamps = new ArrayList<>();
        webcam.setFrameListener(timestamps::add);
        webcam.state().setStreaming(true);

        hardware.advance(0.5);

        assertEquals(5, timestamps.size());
        // A recorded run has to replay with the timestamps it was captured with, so these come
        // off the simulated clock rather than System.nanoTime.
        for (int i = 1; i < timestamps.size(); i++) {
            assertTrue(timestamps.get(i) >= timestamps.get(i - 1),
                    "timestamps must not go backwards: " + timestamps);
        }
        assertTrue(timestamps.get(timestamps.size() - 1) <= 500_000_000L,
                "half a simulated second is 5e8 ns, got " + timestamps);
    }

    @Test
    void aCameraThatIsNotStreamingOwesNothing() {
        // Before VisionPortal starts a stream, and after it stops one. A camera that banked frames
        // while stopped would deliver them all at once the moment it restarted.
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        List<Long> timestamps = new ArrayList<>();
        webcam.setFrameListener(timestamps::add);

        hardware.advance(1.0);
        assertEquals(0, timestamps.size(), "a stopped camera should deliver nothing");

        webcam.state().setStreaming(true);
        hardware.advance(0.1);
        int afterStarting = timestamps.size();
        assertTrue(afterStarting > 0, "a started camera should deliver frames");

        webcam.state().setStreaming(false);
        hardware.advance(1.0);
        assertEquals(afterStarting, timestamps.size(),
                "stopping should stop frames, not bank them");

        webcam.state().setStreaming(true);
        hardware.advance(1.0 / 30.0);
        assertEquals(afterStarting + 1, timestamps.size(),
                "restarting should not flush a backlog accrued while stopped");
    }

    @Test
    void aCameraWithNoListenerRendersNothingAndBanksNothing() {
        // The rendering cost is only paid for a camera something is actually consuming, and the
        // frames that went unrendered must not arrive in a burst when one attaches.
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        webcam.state().setStreaming(true);

        hardware.advance(1.0);
        assertEquals(0, source.renders);

        List<Long> timestamps = new ArrayList<>();
        webcam.setFrameListener(timestamps::add);
        hardware.advance(1.0 / 30.0);

        assertEquals(1, timestamps.size(),
                "attaching a listener should not flush a second of unrendered frames");
    }

    /** An executor that holds every task until the test runs it: a render thread, by hand. */
    private static final class HeldExecutor implements Executor {

        private final List<Runnable> held = new ArrayList<>();

        @Override
        public void execute(Runnable task) {
            held.add(task);
        }

        void runAll() {
            List<Runnable> now = new ArrayList<>(held);
            held.clear();
            for (Runnable task : now) {
                task.run();
            }
        }
    }

    @Test
    void aRealTimeCameraRendersOnlyTheNewestFrameOfALongCycle() {
        // The spiral this prevents: a cycle that ran 200 ms late, at a multiplier of 4, owes 24
        // frames at 30 fps. Rendering all of them is seconds of work that makes the next cycle
        // later still. A real camera whose reader fell behind hands over its newest buffer only.
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        List<Long> timestamps = new ArrayList<>();
        webcam.setFrameListener(timestamps::add);
        HeldExecutor renderThread = new HeldExecutor();
        webcam.setFrameExecutor(renderThread);
        webcam.state().setStreaming(true);

        hardware.advance(0.2 * 4);
        renderThread.runAll();

        assertEquals(1, timestamps.size(), "one long cycle should render one frame, not 24");
        assertEquals(1, webcam.state().framesDelivered());
        assertEquals(23, webcam.state().framesSkipped());
        assertEquals(800_000_000L, timestamps.get(0), 1_000L,
                "the frame rendered is the newest, stamped at the end of the cycle");
    }

    @Test
    void aRealTimeCameraSkipsFramesThatComeDueWhileOneIsStillRendering() {
        // Ticks keep coming while a slow frame renders. Queuing a render per tick would build a
        // backlog the render thread never clears; the frames are skipped instead.
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        List<Long> timestamps = new ArrayList<>();
        webcam.setFrameListener(timestamps::add);
        HeldExecutor renderThread = new HeldExecutor();
        webcam.setFrameExecutor(renderThread);
        webcam.state().setStreaming(true);

        for (int tick = 0; tick < 50; tick++) {
            hardware.advance(0.02);
        }
        assertEquals(1, renderThread.held.size(), "only one render may be in flight");
        renderThread.runAll();
        assertEquals(1, timestamps.size());

        hardware.advance(1.0 / 30.0);
        renderThread.runAll();
        assertEquals(2, timestamps.size(), "once the render finishes, the next due frame goes");
        FakeHardwareMap inLine = mapWithCamera(new CountingSource(), 30.0);
        inLine.webcam("Webcam 1").setFrameListener(timestamp -> { });
        inLine.webcam("Webcam 1").state().setStreaming(true);
        for (int tick = 0; tick < 50; tick++) {
            inLine.advance(0.02);
        }
        inLine.advance(1.0 / 30.0);
        assertEquals(inLine.webcam("Webcam 1").state().framesDelivered(),
                webcam.state().framesDelivered() + webcam.state().framesSkipped(),
                "every frame the clock owed is either delivered or counted as skipped");
    }

    @Test
    void aRealTimeFrameShowsTheWorldAsItWasWhenTheFrameCameDue() {
        // The render runs later, on another thread, while the tick moves the robot on. The frame
        // has to show the pose its timestamp claims, not wherever the robot got to since.
        List<Object> pinnedAtDue = new ArrayList<>();
        List<Object> drawnFrom = new ArrayList<>();
        final Object[] live = {"pose at the due instant"};
        FrameSource source = new FrameSource() {
            @Override
            public void render(SyntheticFrame frame) {
                drawnFrom.add(live[0]);
            }

            @Override
            public FrameSource frozen() {
                final Object pinned = live[0];
                pinnedAtDue.add(pinned);
                return frame -> drawnFrom.add(pinned);
            }
        };
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        webcam.setFrameListener(timestamp -> webcam.renderFrame(new SyntheticFrame(4, 4)));
        HeldExecutor renderThread = new HeldExecutor();
        webcam.setFrameExecutor(renderThread);
        webcam.state().setStreaming(true);

        hardware.advance(1.0 / 30.0);
        live[0] = "pose a tick later";
        renderThread.runAll();

        assertEquals(List.of("pose at the due instant"), drawnFrom);
        assertEquals(1, pinnedAtDue.size());
    }

    @Test
    void aPipelineThatThrowsOnTheRenderThreadStillFailsTheRun() {
        CountingSource source = new CountingSource();
        FakeHardwareMap hardware = mapWithCamera(source, 30.0);
        FakeWebcam webcam = hardware.webcam("Webcam 1");
        IllegalStateException broken = new IllegalStateException("pipeline exploded");
        webcam.setFrameListener(timestamp -> {
            throw broken;
        });
        HeldExecutor renderThread = new HeldExecutor();
        webcam.setFrameExecutor(renderThread);
        webcam.state().setStreaming(true);

        hardware.advance(1.0 / 30.0);
        renderThread.runAll();

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> hardware.advance(0.02));
        assertSame(broken, thrown);
    }
}

package org.ngicollective.ftcsim.hardware;

import com.qualcomm.robotcore.hardware.HardwareDevice;
import com.qualcomm.robotcore.util.SerialNumber;

import org.firstinspires.ftc.robotcore.external.function.Consumer;
import org.firstinspires.ftc.robotcore.external.function.Continuation;
import org.firstinspires.ftc.robotcore.external.function.ContinuationResult;
import org.firstinspires.ftc.robotcore.external.hardware.camera.CameraCharacteristics;
import org.firstinspires.ftc.robotcore.external.hardware.camera.WebcamName;
import org.firstinspires.ftc.robotcore.internal.system.Deadline;
import org.ngicollective.ftcsim.behavior.Behavior;
import org.ngicollective.ftcsim.behavior.CameraBehaviors;
import org.ngicollective.ftcsim.behavior.CameraState;
import org.ngicollective.ftcsim.camera.FrameSource;
import org.ngicollective.ftcsim.camera.SyntheticFrame;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A simulated webcam, as the hardware map sees it.
 *
 * <p>An OpMode's {@code hardwareMap.get(WebcamName.class, "Webcam 1")} has to return something
 * before {@code VisionPortal} is ever involved, and this is it. It is also where the camera's
 * frames come from: whoever builds the camera plumbing asks this device for its
 * {@link FrameSource}, so the name a student writes in an OpMode is what decides what that camera
 * sees.</p>
 *
 * <p>Frames are emitted from {@link #advance}, off the simulated clock, which is what makes a
 * vision run repeatable rather than dependent on how fast the host happens to be.</p>
 *
 * <p>Most of {@link WebcamName} is answered with the simplest true thing. {@code VisionPortal}
 * never asks for the serial number, USB device name, attachment state or camera characteristics
 * &mdash; verified against the SDK's own source &mdash; so elaborating them would be inventing
 * detail no caller reads. What it <em>does</em> ask is {@link #isWebcam()}, and the answer has to
 * be yes or the portal takes a different branch entirely.</p>
 */
public class FakeWebcam extends FakeDevice<CameraState> implements WebcamName {

    /** Told when the simulated clock says a frame is due. */
    public interface FrameListener {

        /**
         * @param timestampNanos when the frame was taken, on the simulated clock, so that a
         *     recorded run replays with the same timestamps it was captured with
         */
        void onFrameDue(long timestampNanos);
    }

    private final FrameSource frameSource;
    private volatile FrameListener listener;

    /** Where frames are delivered in real time, or {@code null} to deliver every one in line. */
    private volatile Executor frameExecutor;

    /** Whether a real-time frame is still being rendered; a newer one is skipped, not queued. */
    private final AtomicBoolean rendering = new AtomicBoolean();

    /** The source the frame now being delivered in real time was pinned to when it came due. */
    private volatile FrameSource inFlight;

    /** What a real-time delivery threw, to be rethrown on the thread that advances the clock. */
    private final AtomicReference<Throwable> deliveryFailure = new AtomicReference<>();

    FakeWebcam(String configuredName, FrameSource frameSource, double framesPerSecond,
               Behavior<CameraState> behavior) {
        super(configuredName, new CameraState(framesPerSecond), behavior);
        this.frameSource = frameSource;
    }

    FakeWebcam(String configuredName, FrameSource frameSource, double framesPerSecond) {
        this(configuredName, frameSource, framesPerSecond, CameraBehaviors.streaming());
    }

    /** Where this camera's pixels come from. */
    public FrameSource frameSource() {
        return frameSource;
    }

    /**
     * Draws the frame now being delivered.
     *
     * <p>What a listener calls from {@link FrameListener#onFrameDue}. In line, that is just
     * {@link #frameSource()}. Delivered in real time, it is the source as it stood when the frame
     * came due, so the picture matches its timestamp even though the robot has moved on by the
     * time it is drawn.</p>
     */
    public void renderFrame(SyntheticFrame frame) {
        FrameSource pinned = inFlight;
        (pinned == null ? frameSource : pinned).render(frame);
    }

    /**
     * Registers the camera plumbing that wants frames, or {@code null} to detach it.
     *
     * <p>One listener, not a list: this models a physical camera, and a second consumer of the
     * same sensor is not a thing that exists.</p>
     */
    public void setFrameListener(FrameListener listener) {
        this.listener = listener;
    }

    /**
     * Delivers frames on {@code executor}, newest only, instead of every frame on the caller.
     *
     * <p>{@code null}, the default, is the simulated camera: every frame the simulated clock owes
     * is rendered in line, by whoever advanced the clock, so a test sees the same frames on any
     * machine. That is the wrong camera for a session running against the wall clock. Rendering a
     * frame costs real time &mdash; around 200 ms each on a cold JVM &mdash; and rendering it on the
     * thread that moves the robot makes that thread late, a late cycle owes more simulated time,
     * more time owes more frames, and the robot ends up in slow motion behind its own camera.</p>
     *
     * <p>Given an executor, this camera behaves like a real one whose reader has fallen behind: the
     * sensor keeps its frame rate, a frame being rendered is never interrupted, and of the frames
     * that came due meanwhile only the newest is ever rendered. The rest are counted in
     * {@link org.ngicollective.ftcsim.behavior.CameraState#framesSkipped()}, never queued. A
     * listener that throws on the executor has that failure rethrown from the next
     * {@link #advance}, so a broken pipeline still ends the run that owns it.</p>
     */
    public void setFrameExecutor(Executor executor) {
        this.frameExecutor = executor;
    }

    @Override
    public void advance(double elapsedSeconds) {
        rethrowDeliveryFailure();
        super.advance(elapsedSeconds);

        FrameListener current = listener;
        if (current == null) {
            // Nothing is consuming this camera, so nothing was rendered. Forgetting the frames is
            // what stops a burst arriving the moment something attaches.
            state().dropFramesDue();
            return;
        }
        Executor executor = frameExecutor;
        if (executor == null) {
            int due = state().takeFramesDue();
            for (int i = 0; i < due; i++) {
                current.onFrameDue(nowNanos());
            }
            return;
        }
        deliverNewest(current, executor);
    }

    private void deliverNewest(final FrameListener current, Executor executor) {
        if (!rendering.compareAndSet(false, true)) {
            state().skipFramesDue();
            return;
        }
        if (!state().takeNewestFrameDue()) {
            rendering.set(false);
            return;
        }
        final long timestampNanos = nowNanos();
        // Read here, on the thread that owns the simulation, while nothing is moving it.
        final FrameSource pinned = frameSource.frozen();
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    inFlight = pinned;
                    try {
                        current.onFrameDue(timestampNanos);
                    } catch (Throwable e) {
                        deliveryFailure.compareAndSet(null, e);
                    } finally {
                        inFlight = null;
                        rendering.set(false);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            // The session is shutting down and took its render thread with it; there is no one
            // left to show the frame to.
            rendering.set(false);
        }
    }

    private void rethrowDeliveryFailure() {
        Throwable failure = deliveryFailure.getAndSet(null);
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        if (failure != null) {
            throw new IllegalStateException("a camera frame could not be delivered", failure);
        }
    }

    private long nowNanos() {
        return (long) (state().elapsedSeconds() * 1_000_000_000L);
    }

    @Override
    public String getDeviceName() {
        return "Simulated Webcam";
    }

    @Override
    public void resetDeviceConfigurationForOpMode() {
        // Nothing on a rendered camera is configurable, so there is nothing to put back.
    }

    @Override
    public boolean isWebcam() {
        return true;
    }

    @Override
    public boolean isCameraDirection() {
        return false;
    }

    @Override
    public boolean isSwitchable() {
        return false;
    }

    @Override
    public boolean isUnknown() {
        return false;
    }

    @Override
    public SerialNumber getSerialNumber() {
        return SerialNumber.createFake();
    }

    @Override
    public String getUsbDeviceNameIfAttached() {
        return null;
    }

    @Override
    public boolean isAttached() {
        return true;
    }

    @Override
    public boolean requestCameraPermission(Deadline deadline) {
        return true;
    }

    @Override
    public void asyncRequestCameraPermission(android.content.Context context, Deadline deadline,
                                             Continuation<? extends Consumer<Boolean>>
                                                     continuation) {
        // A simulated camera is always permitted: there is no operating system to ask.
        continuation.dispatch(new ContinuationResult<Consumer<Boolean>>() {
            @Override
            public void handle(Consumer<Boolean> consumer) {
                consumer.accept(true);
            }
        });
    }

    @Override
    public CameraCharacteristics getCameraCharacteristics() {
        // Nothing on the VisionPortal path reads this; a simulated camera has no UVC descriptors
        // to report, and inventing some would be detail with no reader.
        return null;
    }

    @Override
    public Manufacturer getManufacturer() {
        return HardwareDevice.Manufacturer.Other;
    }
}

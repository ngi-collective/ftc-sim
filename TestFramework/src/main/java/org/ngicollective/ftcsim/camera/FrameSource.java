package org.ngicollective.ftcsim.camera;

/**
 * Where a simulated camera's pixels come from.
 *
 * <p>The seam that lets the same camera plumbing serve two purposes. A rendered scene is the point
 * of the exercise, but a real webcam behind the same interface is worth keeping: when a detection
 * looks wrong, being able to put a printed tag in front of an actual lens answers "is the detector
 * broken, or is my renderer?" without changing a line of the OpMode under test.</p>
 *
 * <p>Deliberately free of Android and OpenCV, so a source can be exercised on a plain JVM.</p>
 */
public interface FrameSource {

    /**
     * Draws the next frame.
     *
     * <p>The frame is the caller's, and its size is the resolution the OpMode asked for. A source
     * is expected to adapt to it rather than impose its own, because a real camera does.</p>
     */
    void render(SyntheticFrame frame);

    /**
     * This source as it is right now, for a frame that will be drawn later on another thread.
     *
     * <p>A frame is taken at one instant and may be rendered some time after it. A source whose
     * picture depends on state that keeps moving &mdash; a robot's pose &mdash; returns a copy
     * pinned to the present, so the frame shows the field as it was when the frame was due rather
     * than half of one tick and half of the next. A source with nothing to pin returns itself.</p>
     */
    default FrameSource frozen() {
        return this;
    }
}

package org.ngicollective.ftcsim.behavior;

/**
 * A simulated Limelight's clock and settings.
 *
 * <p>The clock is written by the simulation and the settings by whichever thread the OpMode called
 * the SDK on, so every method is synchronized.</p>
 */
public final class LimelightState {

    private final double framesPerSecond;
    private double elapsedSeconds;
    private double secondsSinceFrame;
    private boolean frameDue;
    private int pipeline;
    private Double yawDegrees;

    public LimelightState(double framesPerSecond) {
        this.framesPerSecond = framesPerSecond;
    }

    public double framesPerSecond() {
        return framesPerSecond;
    }

    public synchronized double elapsedSeconds() {
        return elapsedSeconds;
    }

    synchronized void tick(double seconds) {
        elapsedSeconds += seconds;
        secondsSinceFrame += seconds;
        double interval = 1.0 / framesPerSecond;
        // The sliver keeps a rate that matches the simulation's own step from slipping a frame to
        // rounding.
        if (secondsSinceFrame >= interval - 1e-9) {
            secondsSinceFrame = Math.max(0.0, secondsSinceFrame - interval) % interval;
            frameDue = true;
        }
    }

    /** Whether a frame has come due since this was last asked. */
    public synchronized boolean takeFrameDue() {
        boolean due = frameDue;
        frameDue = false;
        return due;
    }

    /** The selected pipeline, 0 to 9. */
    public synchronized int pipeline() {
        return pipeline;
    }

    public synchronized void setPipeline(int index) {
        if (index < 0 || index > 9) {
            throw new IllegalArgumentException("a Limelight has pipelines 0 to 9, not " + index);
        }
        pipeline = index;
    }

    /** The heading last sent with {@code updateRobotOrientation}, or null before the first. */
    public synchronized Double yawDegrees() {
        return yawDegrees;
    }

    public synchronized void setYawDegrees(double degrees) {
        yawDegrees = degrees;
    }
}

package org.ngicollective.ftcsim.behavior;

/** How a simulated Limelight spends time. */
public final class LimelightBehaviors {

    private LimelightBehaviors() {
    }

    /** Powered and taking frames, which a real one does whether or not an OpMode is reading it. */
    public static Behavior<LimelightState> running() {
        return LimelightState::tick;
    }
}

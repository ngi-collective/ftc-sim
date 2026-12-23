package org.ngicollective.ftcsim.dashboard;

import org.ngicollective.ftcsim.camera.FrameSource;
import org.ngicollective.ftcsim.dashboard.protocol.Alliance;
import org.ngicollective.ftcsim.dashboard.protocol.BehaviorSpec;
import org.ngicollective.ftcsim.dashboard.protocol.BodiesPayload;
import org.ngicollective.ftcsim.dashboard.protocol.CameraMountPayload;
import org.ngicollective.ftcsim.dashboard.protocol.DeviceState;
import org.ngicollective.ftcsim.dashboard.protocol.GamepadState;
import org.ngicollective.ftcsim.dashboard.protocol.OpModeInfo;
import org.ngicollective.ftcsim.dashboard.protocol.OpModeStatus;
import org.ngicollective.ftcsim.dashboard.protocol.ScenariosPayload;
import org.ngicollective.ftcsim.dashboard.protocol.ScenePayload;
import org.ngicollective.ftcsim.dashboard.protocol.ScorePayload;
import org.ngicollective.ftcsim.dashboard.protocol.SimConfigPayload;
import org.ngicollective.ftcsim.dashboard.protocol.SimPose;
import org.ngicollective.ftcsim.dashboard.protocol.SimStatus;
import org.ngicollective.ftcsim.dashboard.protocol.TelemetryFrame;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The backend of a dashboard that has no robot yet: see {@link DashboardSetup}.
 *
 * <p>It answers the greeting honestly &mdash; no OpModes, nothing running, no geometry, no scene,
 * no camera &mdash; so the page renders its strips and the config builder and nothing that claims
 * a robot exists. Nothing here ever pushes, so its subscriptions are dropped.</p>
 *
 * <p>Requests that need a robot are refused with a message that says where to get one. The two a
 * browser sends unasked on connect, its alliance and its clock speed, are kept instead: they are
 * the operator's preferences, and the protocol carries them over to the real session when it
 * starts, so the strip and the robot agree without the browser having to reconnect.</p>
 */
final class SetupDashboardBackend implements DashboardBackend {

    private final String advice;
    private volatile SimStatus simStatus = new SimStatus(1.0, false, Alliance.RED);
    // Kept so a pause pressed while building a config shows as paused, and can be undone.
    private final List<Consumer<SimStatus>> simStatusListeners = new CopyOnWriteArrayList<>();

    /** @param configName the robot config the session is waiting for, to name in refusals */
    SetupDashboardBackend(String configName) {
        this.advice = "there is no robot to simulate yet: create one in the config builder and "
                + "save it as \"" + configName + "\"";
    }

    @Override
    public List<OpModeInfo> listOpModes() {
        // An ArrayList, for the reason LayoutStore.list() gives: this goes straight to Gson.
        return new ArrayList<>();
    }

    @Override
    public void initOpMode(String className) {
        throw new IllegalStateException(advice);
    }

    @Override
    public void start() {
        throw new IllegalStateException(advice);
    }

    @Override
    public void stop() {
        // Nothing is running, so there is nothing to stop; a stop is never an error.
    }

    @Override
    public OpModeStatus status() {
        return OpModeStatus.stopped();
    }

    @Override
    public void subscribeStatus(Consumer<OpModeStatus> listener) {
    }

    @Override
    public void subscribeTelemetry(Consumer<TelemetryFrame> listener) {
    }

    @Override
    public void subscribeDeviceState(Consumer<List<DeviceState>> listener) {
    }

    @Override
    public void subscribeSimPose(Consumer<SimPose> listener) {
    }

    @Override
    public SimConfigPayload simConfig() {
        return null;
    }

    @Override
    public void subscribeSimConfig(Consumer<SimConfigPayload> listener) {
    }

    @Override
    public FrameSource cameraFrames() {
        return null;
    }

    @Override
    public ScenePayload scene() {
        return null;
    }

    @Override
    public void subscribeScene(Consumer<ScenePayload> listener) {
    }

    @Override
    public CameraMountPayload cameraMount() {
        return null;
    }

    @Override
    public void setCameraMount(double forwardMetres, double leftMetres, double heightMetres,
                               double yawDegrees, double pitchDegrees, double rollDegrees) {
        throw new IllegalStateException(advice);
    }

    @Override
    public Path saveCameraMount() {
        throw new IllegalStateException(advice);
    }

    @Override
    public void revertCameraMount() {
        throw new IllegalStateException(advice);
    }

    @Override
    public void subscribeCameraMount(Consumer<CameraMountPayload> listener) {
    }

    @Override
    public void subscribeBodies(Consumer<BodiesPayload> listener) {
    }

    @Override
    public ScorePayload score() {
        return null;
    }

    @Override
    public void subscribeScore(Consumer<ScorePayload> listener) {
    }

    @Override
    public ScenariosPayload scenarios() {
        return null;
    }

    @Override
    public void loadScenario(String name) {
        throw new IllegalStateException(advice);
    }

    @Override
    public SimStatus simStatus() {
        return simStatus;
    }

    @Override
    public void subscribeSimStatus(Consumer<SimStatus> listener) {
        simStatusListeners.add(listener);
    }

    @Override
    public void setSimTime(double multiplier, boolean paused) {
        // Refused here as the real backend refuses it, or it is carried over at startup and
        // throws there instead, after the camera port is taken.
        if (!Double.isFinite(multiplier)) {
            throw new IllegalArgumentException(
                    "the time multiplier must be a finite number, not " + multiplier);
        }
        publish(new SimStatus(multiplier, paused, simStatus.alliance));
    }

    private void publish(SimStatus next) {
        simStatus = next;
        for (Consumer<SimStatus> listener : simStatusListeners) {
            listener.accept(next);
        }
    }

    @Override
    public void stepSim(int ticks) {
        throw new IllegalStateException(advice);
    }

    @Override
    public void placeRobot(double xMetres, double yMetres, double headingDegrees) {
        throw new IllegalStateException(advice);
    }

    @Override
    public void setAlliance(Alliance alliance) {
        publish(new SimStatus(simStatus.multiplier, simStatus.paused, alliance));
    }

    @Override
    public void injectGamepadState(int gamepad, GamepadState state) {
        // Sent 20 times a second by an attached controller; with no robot it drives nothing,
        // and refusing it would fill the error strip.
    }

    @Override
    public void overrideDeviceBehavior(String device, BehaviorSpec spec) {
        throw new IllegalStateException(advice);
    }

    @Override
    public void resetDeviceBehavior(String device) {
        throw new IllegalStateException(advice);
    }

    @Override
    public void close() {
    }
}

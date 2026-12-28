package org.ngicollective.ftcsim.hardware;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.qualcomm.hardware.limelightvision.Limelight3A;

import org.ngicollective.ftcsim.behavior.LimelightBehaviors;
import org.ngicollective.ftcsim.behavior.LimelightState;
import org.ngicollective.ftcsim.camera.LimelightVision;
import org.ngicollective.ftcsim.camera.SceneFrameSource;
import org.ngicollective.ftcsim.camera.SimulatedCamera;
import org.ngicollective.ftcsim.camera.Vec3;
import org.ngicollective.ftcsim.physics.FieldPhysics;
import org.ngicollective.ftcsim.sim.LimelightConfig;
import org.ngicollective.ftcsim.sim.Pose2d;
import org.ngicollective.ftcsim.sim.SensorConfig;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Limelight 3A, simulated at the network rather than at the driver.
 *
 * <p>An OpMode gets the SDK's own {@link Limelight3A}, unmodified, which polls a real HTTP server
 * on this machine. So its connection checks, its result parsing and its quirks are the ones that
 * run on the robot; only what the camera sees is made up. {@link LimelightVision} works that
 * out.</p>
 *
 * <p>Every pipeline is an AprilTag pipeline. Requests with no simulation behind them (snapshots,
 * calibration, Python, uploading a pipeline) are refused, which the SDK reports as {@code false} or
 * an empty result, and each is named once on the console.</p>
 *
 * <p>The SDK polls in real time on its own thread, while frames are taken in simulated time. In the
 * dashboard the two match. A test that steps faster than real time should call
 * {@link #awaitPoll} before reading a result.</p>
 */
public class FakeLimelight extends FakeDevice<LimelightState> implements LimelightServer.Endpoint {

    /** Milliseconds from exposure to the start of processing. An estimate for 640x480. */
    private static final double CAPTURE_LATENCY_MILLIS = 15.0;

    /** Milliseconds spent finding tags. An estimate for 640x480. */
    private static final double TARGETING_LATENCY_MILLIS = 10.0;

    /** How far short of a tag something may be hit and still be the plate the tag is stuck to. */
    private static final double OWN_PLATE_METRES = 0.05;

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private final LimelightConfig config;
    private final SimulatedCamera camera;
    private final SceneFrameSource field;
    private final LimelightVision vision;
    private final Deque<Frame> processing = new ArrayDeque<>();

    private FieldPhysics physics;
    private int frames;
    private volatile Limelight3A driver;

    private final Object published = new Object();
    private String results = "{\"v\":0}";
    private int publishedFrame;
    private int polledFrame;

    FakeLimelight(LimelightConfig config, SceneFrameSource field, LimelightVision vision) {
        super(config.name(), new LimelightState(config.framesPerSecond()),
                LimelightBehaviors.running());
        this.config = config;
        this.field = field;
        this.vision = vision;
        this.camera = new SimulatedCamera(config.name(),
                LimelightVision.lens(config.widthPixels(), config.heightPixels()),
                config.mount().pose());
    }

    /**
     * The SDK driver an OpMode is given.
     *
     * <p>Made, and the port opened, when it is first asked for, so that a robot with a Limelight
     * costs nothing to a program that does not use it.</p>
     */
    synchronized Limelight3A driver() {
        if (driver == null) {
            driver = LimelightServer.connect(configuredName(), this);
        }
        return driver;
    }

    void setPhysics(FieldPhysics physics) {
        this.physics = physics;
    }

    @Override
    public void advance(double elapsedSeconds) {
        super.advance(elapsedSeconds);
        double now = state().elapsedSeconds();
        // Looking costs a ray per tag, so not until an OpMode has asked for the camera.
        if (state().takeFrameDue() && driver != null) {
            Pose2d robot = field.robotPose();
            JsonObject seen = vision.look(field.scene(), camera, robot,
                    (lens, target) -> blocked(robot, lens, target), state().yawDegrees());
            seen.addProperty("fidx", ++frames);
            seen.addProperty("ts", now * 1000.0);
            seen.addProperty("cl", CAPTURE_LATENCY_MILLIS);
            seen.addProperty("tl", TARGETING_LATENCY_MILLIS);
            seen.addProperty("pID", state().pipeline());
            seen.addProperty("pTYPE", "pipe_fiducial");
            processing.add(new Frame(frames, seen.toString(),
                    now + (CAPTURE_LATENCY_MILLIS + TARGETING_LATENCY_MILLIS) / 1000.0));
        }
        while (!processing.isEmpty() && processing.peek().readyAt <= now + 1e-9) {
            Frame ready = processing.remove();
            synchronized (published) {
                results = ready.json;
                publishedFrame = ready.number;
            }
        }
    }

    private boolean blocked(Pose2d robot, Vec3 lens,
                            Vec3 target) {
        if (physics == null) {
            return false;
        }
        double dx = target.x() - lens.x();
        double dy = target.y() - lens.y();
        double dz = target.z() - lens.z();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double hit = physics.rangeAlong(SensorConfig.beam(configuredName(),
                config.mount().forwardMetres(), config.mount().leftMetres(),
                config.mount().heightMetres(),
                Math.toDegrees(Math.atan2(dy, dx) - robot.heading()),
                Math.toDegrees(Math.asin(dz / distance)), distance));
        return !Double.isNaN(hit) && hit < distance - OWN_PLATE_METRES;
    }

    /**
     * Waits until the SDK has collected the newest frame, for tests that run faster than real time.
     *
     * @return whether it did so in time
     */
    public boolean awaitPoll(long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        synchronized (published) {
            while (polledFrame < publishedFrame) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    return false;
                }
                published.wait(left);
            }
        }
        // The frame has been handed over; give the driver's thread a moment to parse it.
        Thread.sleep(20);
        return true;
    }

    @Override
    public String handle(String method, String target, String body) {
        String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
        switch (method + " " + path) {
            case "GET /results":
                synchronized (published) {
                    polledFrame = publishedFrame;
                    published.notifyAll();
                    return results;
                }
            case "GET /status":
                return status();
            case "POST /pipeline-switch":
                state().setPipeline(Integer.parseInt(
                        target.substring(target.indexOf("index=") + "index=".length())));
                return "{}";
            case "POST /reload-pipeline":
                return "{}";
            case "POST /update-robotorientation":
                state().setYawDegrees(
                        new JsonParser().parse(body).getAsJsonArray().get(0).getAsDouble());
                return "{}";
            case "POST /upload-fieldmap":
                vision.loadFieldMap(body);
                return "{}";
            default:
                if (REPORTED.add(method + " " + path)) {
                    System.err.println("[limelight] \"" + configuredName() + "\" does not simulate "
                            + method + " " + path + ", so that call fails");
                }
                return null;
        }
    }

    private String status() {
        JsonObject status = new JsonObject();
        status.addProperty("name", configuredName());
        status.addProperty("fps", state().framesPerSecond());
        status.addProperty("pipelineIndex", state().pipeline());
        status.addProperty("pipelineType", "pipe_fiducial");
        Double yaw = state().yawDegrees();
        status.addProperty("finalYaw", yaw == null ? 0.0 : yaw);
        return status.toString();
    }

    @Override
    public Manufacturer getManufacturer() {
        return Manufacturer.LimelightVision;
    }

    @Override
    public String getDeviceName() {
        return "Simulated Limelight 3A";
    }

    @Override
    public void resetDeviceConfigurationForOpMode() {
        // Nothing to put back: every INIT builds a new robot, and so a new Limelight.
    }

    /** A frame that has been taken and is not finished being worked on. */
    private static final class Frame {
        final int number;
        final String json;
        final double readyAt;

        Frame(int number, String json, double readyAt) {
            this.number = number;
            this.json = json;
            this.readyAt = readyAt;
        }
    }
}

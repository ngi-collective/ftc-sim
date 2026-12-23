package org.ngicollective.ftcsim.dashboard;

import org.ngicollective.ftcsim.camerastream.MjpegServer;
import org.ngicollective.ftcsim.dashboard.protocol.CameraStreamInfo;
import org.ngicollective.ftcsim.hardware.SimulatedRobot;
import org.ngicollective.ftcsim.sim.SimConfigFiles;

import java.io.IOException;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Starts a dashboard session from the command line: discover the team's OpModes and simulated robot
 * on the classpath, then serve them.
 *
 * <pre>
 * mise run dashboard                          # default host, package, ports and layout directory
 * mise run dashboard --args "--port 9000"
 * mise run dashboard --args "--camera-port 9100"
 * mise run dashboard --args "--host 192.168.1.50"   # reachable from another machine
 * mise run dashboard --args "--layouts ../shared-layouts"
 * mise run dashboard --args "--scenario practice-balls"  # an arrangement from TeamCode/scenarios
 * mise run dashboard --args "--robot-config comp"  # needs robot-config/comp.json (default: example)
 * </pre>
 *
 * <p><b>With no robot config</b> &mdash; {@code robot-config/<name>.json} missing, or there but
 * refused by {@code RobotConfig.load} &mdash; there is no robot to build, so the session starts
 * waiting instead of failing: the page opens on the config builder, and saving that config there
 * starts the simulation. See {@link DashboardSetup}. With a config that loads, startup is what it
 * always was.</p>
 */
public final class DashboardMain {

    private static final String DEFAULT_PACKAGE = "org.firstinspires.ftc.teamcode";
    private static final int DEFAULT_PORT = 8765;

    /**
     * The camera stream's port, next to the socket's.
     *
     * <p>Its own port because it is its own protocol: plain HTTP that a browser's {@code <img>}
     * consumes directly, rather than frames smuggled through the JSON socket.</p>
     */
    private static final int DEFAULT_CAMERA_PORT = 8766;

    /** The path the stream answers on, which reads like what it is in a browser's address bar. */
    private static final String CAMERA_PATH = "/camera";

    /**
     * Camera frame rate.
     *
     * <p>Half the simulated camera's 30 fps: at 15 the view reads as live, and a frame costs a full
     * render plus a JPEG encode. This makes the panel a sampled view of what the camera sees, not a
     * record of every frame a detector was handed.</p>
     */
    private static final double CAMERA_FRAMES_PER_SECOND = 15;

    /**
     * Relative to the module the task runs in, which is TeamCode: saved layouts land beside the
     * OpModes and the robot configuration they describe, and get committed with them.
     */
    private static final String DEFAULT_LAYOUT_DIRECTORY = "robot-layouts";

    // Loopback, and a concrete address rather than the wildcard: see DashboardServer's constructor
    // for what a dual-stack bind does to this WebSocket library on macOS.
    private static final String DEFAULT_HOST = "127.0.0.1";

    /** Where the socket listens when the front owns the public port: reachable only through it. */
    private static final String LOOPBACK = "127.0.0.1";

    /**
     * The robot config a session needs before it can build a robot: the one TeamCode's
     * {@code ExampleRobot} reads. A team whose {@code SimulatedRobot} reads another names it with
     * {@code --robot-config}.
     */
    private static final String DEFAULT_ROBOT_CONFIG = "example";

    private DashboardMain() {
    }

    /**
     * Starts a session and blocks, which is what a dashboard started from a shell wants.
     *
     * <p>{@link #start} is the same session without the blocking, for a caller that has to own
     * the thread it runs on &mdash; see {@code DashboardHost}, which has an Android main looper
     * to pump.</p>
     */
    public static void main(String[] args) throws Exception {
        start(args);
        Thread.currentThread().join();
    }

    /** Everything a session is, started and serving, with nothing blocked. */
    public static void start(String[] args) throws Exception {
        String host = argument(args, "--host", DEFAULT_HOST);
        int port = Integer.parseInt(argument(args, "--port", String.valueOf(DEFAULT_PORT)));
        LayoutStore layouts =
                new LayoutStore(Paths.get(argument(args, "--layouts", DEFAULT_LAYOUT_DIRECTORY)));
        // The same directory SimConfigFiles reads robots from, so a robot saved in the builder is
        // the one the next INIT drives.
        RobotConfigStore robotConfigs = new RobotConfigStore(SimConfigFiles.directory());
        org.ngicollective.ftcsim.sim.RobotConfigStore robotConfig =
                org.ngicollective.ftcsim.sim.RobotConfigStore.standard(
                        argument(args, "--robot-config", DEFAULT_ROBOT_CONFIG));

        System.out.println("[dashboard] layouts: " + layouts.directory());
        System.out.println("[dashboard] robot configs: " + robotConfigs.directory());

        // Asked before anything builds a robot, because building one is what a missing or broken
        // config fails: a SimulatedRobot reads its file in its constructor, so discovery itself
        // would throw. Absent is not an error here, it is the reason the builder exists.
        org.ngicollective.ftcsim.sim.RobotConfigStore.Check check = robotConfig.check();
        // Whichever session is live, for the shutdown hook: the waiting one, then the real one.
        AtomicReference<DashboardSession> live = new AtomicReference<>();
        DashboardSetup setup = null;
        DashboardSession session;
        if (check.present()) {
            session = startSession(args, host);
        } else {
            setup = new DashboardSetup(robotConfig, () -> {
                DashboardSession started;
                try {
                    started = startSession(args, host);
                } catch (Exception e) {
                    // The page hears about this through config/error and config/list; the log
                    // has to say it as well, or a terminal reads like a session that started.
                    System.err.println("[dashboard] the robot config was saved, but the "
                            + "simulation could not start: " + e);
                    throw e;
                }
                live.set(started);
                return started;
            });
            session = new DashboardSession(new SetupDashboardBackend(setup.name()), null, null);
            System.out.println("[dashboard] no robot to simulate yet: " + check.problem());
            System.out.println("[dashboard] the page opens on the config builder; save \""
                    + setup.name() + "\" there to start the simulation");
        }

        // With the UI built in, the page and the socket share the asked-for port: the front
        // serves the page there and hands WebSocket upgrades to the socket on a loopback port of
        // its own. Without it, the socket takes the port itself, which is what a script expects.
        Function<String, byte[]> ui = DashboardFront.classpathUi(DashboardMain.class.getClassLoader());
        DashboardServer server = ui == null
                ? new DashboardServer(session.backend, layouts, robotConfigs, setup, host, port,
                        session.cameraStream)
                : new DashboardServer(session.backend, layouts, robotConfigs, setup, LOOPBACK, 0,
                        session.cameraStream);
        live.compareAndSet(null, session);
        final DashboardFront[] front = new DashboardFront[1];
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            live.get().close();
            try {
                if (front[0] != null) {
                    front[0].close();
                }
                server.stop(1000);
            } catch (IOException e) {
                System.err.println("[dashboard] closing the front: " + e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        server.start();
        if (ui == null) {
            return;
        }
        if (!server.awaitStarted(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("the simulation socket did not bind within 10 s");
        }
        front[0] = new DashboardFront(DashboardServer.resolve(host), port, server::getPort, ui);
        front[0].start();
        System.out.println("[dashboard] open http://" + host + ":" + front[0].port()
                + "/  (simulation on ws://" + host + ":" + front[0].port() + "/ws)");
    }

    /**
     * The simulation proper: discover the OpModes and the robot, build the backend, and start the
     * camera stream. Run at startup when the robot config is there, or later, once a save in the
     * builder puts it there.
     */
    private static DashboardSession startSession(String[] args, String host) throws Exception {
        String packagePrefix = argument(args, "--package", DEFAULT_PACKAGE);
        String robotName = argument(args, "--robot", null);
        String scenarioName = argument(args, "--scenario", null);

        OpModeDiscovery discovery = new OpModeDiscovery(packagePrefix);
        List<OpModeEntry> opModes = discovery.discoverOpModes();
        List<SimulatedRobot> robots = discovery.discoverRobots();

        if (robots.isEmpty()) {
            throw new IllegalStateException(
                    "No SimulatedRobot implementation found under " + packagePrefix + ". The "
                            + "dashboard needs one to know what hardware the robot has; see "
                            + "org.ngicollective.ftcsim.hardware.SimulatedRobot.");
        }
        SimulatedRobot robot = select(robots, robotName);

        System.out.println("[dashboard] robot: " + robot.name()
                + " (" + robots.size() + " configuration(s) found)");
        System.out.println("[dashboard] OpModes: " + opModes.size());
        for (OpModeEntry entry : opModes) {
            System.out.println("[dashboard]   " + entry.info.name + "  (" + entry.info.flavor + ")");
        }

        LocalDashboardBackend backend = new LocalDashboardBackend(robot, opModes);
        // A session that started from the builder gets another try on the next save, so a
        // half-built one must not keep its clock or its camera running.
        MjpegServer camera = null;
        try {
            // Applied to the session rather than to the robot, so it survives an init: see
            // LocalDashboardBackend.loadScene. By name rather than by a scene this method loads
            // itself, so that the one place which remembers what is in force is the one the
            // browser's picker reads back. A misspelled name throws here, naming both places it
            // looked, rather than starting a dashboard that quietly shows the official field.
            if (scenarioName != null) {
                backend.loadScenario(scenarioName);
                System.out.println("[dashboard] scenario: " + scenarioName + "  ("
                        + backend.scene().elements.size() + " game element(s))");
            }

            // Started before the socket advertises it. A robot with no camera gets no stream and
            // no advertisement, and the panel says so.
            CameraStreamInfo cameraStream = null;
            if (backend.cameraFrames() != null) {
                int cameraPort = Integer.parseInt(
                        argument(args, "--camera-port", String.valueOf(DEFAULT_CAMERA_PORT)));
                camera = new MjpegServer(host, cameraPort, CAMERA_PATH, CAMERA_FRAMES_PER_SECOND,
                        new CameraViewFrames(backend));
                camera.start();
                cameraStream = new CameraStreamInfo(camera.url(), CameraViewFrames.width(),
                        CameraViewFrames.height(), CAMERA_FRAMES_PER_SECOND);
                System.out.println("[dashboard] camera: " + camera.url() + "  ("
                        + CameraViewFrames.width() + "x" + CameraViewFrames.height() + " at "
                        + (int) CAMERA_FRAMES_PER_SECOND + " fps)");
            } else {
                System.out.println("[dashboard] camera: none (" + robot.name()
                        + " declares no webcam)");
            }
            return new DashboardSession(backend, cameraStream, camera);
        } catch (Exception | Error e) {
            if (camera != null) {
                camera.close();
            }
            backend.close();
            throw e;
        }
    }

    private static SimulatedRobot select(List<SimulatedRobot> robots, String name) {
        if (name == null) {
            return robots.get(0);
        }
        for (SimulatedRobot robot : robots) {
            if (robot.name().equals(name)) {
                return robot;
            }
        }
        throw new IllegalArgumentException("no simulated robot named \"" + name + "\"");
    }

    private static String argument(String[] args, String flag, String fallback) {
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].equals(flag)) {
                return args[i + 1];
            }
        }
        return fallback;
    }
}

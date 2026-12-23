package org.ngicollective.ftcsim.dashboard;

/**
 * A dashboard started with no robot config, and how it gets a robot.
 *
 * <p>The simulator has no safe default robot: a guessed wheel radius makes every distance a lie,
 * so a session with no robot config cannot build a robot at all. Rather than refuse to start, the
 * dashboard serves the config builder with a backend that has no robot
 * ({@link SetupDashboardBackend}) and says so in {@code config/list}, which sends the browser to
 * the builder. Once a save through the builder makes {@link #robot}
 * {@linkplain org.ngicollective.ftcsim.sim.RobotConfigStore#check() present}, {@link #starter}
 * builds the real session and the protocol switches every browser over to it.</p>
 *
 * <p>{@link #robot} is the same check startup made, so "present" means one thing on both sides of
 * the switch: the file is there and {@code RobotConfig.load} accepts it. A malformed file is
 * absent.</p>
 *
 * <p>A present config is not enough by itself: the session can still fail to start, for example
 * because the camera stream's port is taken. Then {@link #failed} keeps the reason, and
 * {@link #problem()} reports it, because the file now loads and the store has nothing to say. A
 * wait reported with no problem would look to the page like a wait that is over.</p>
 */
final class DashboardSetup {

    /** Builds the real session. Called once {@link #robot} is present. */
    interface Starter {
        DashboardSession start() throws Exception;
    }

    // Fully qualified: this package has a RobotConfigStore of its own, the builder's directory-wide
    // one. This is the single-file existence check the simulator's startup asks.
    final org.ngicollective.ftcsim.sim.RobotConfigStore robot;
    final Starter starter;

    /** Why the last start failed, or null if none has been tried or the file changed since. */
    private volatile String failure;

    DashboardSetup(org.ngicollective.ftcsim.sim.RobotConfigStore robot, Starter starter) {
        this.robot = robot;
        this.starter = starter;
    }

    /**
     * Why the session is still waiting, fit to show a person: the store's reason while the config
     * is missing or broken, otherwise why the last attempt to start failed. Never null: a file
     * written on disk behind the builder's back has had no start tried yet, and a null here reads
     * to the page as a wait that is over.
     */
    String problem() {
        String absent = robot.check().problem();
        if (absent != null) {
            return absent;
        }
        return failure != null ? failure
                : "the robot config is there now but the simulation has not started; save it in "
                        + "the builder to start it";
    }

    /** Records why {@link #starter} failed, so {@link #problem()} can say so. */
    void failed(Exception cause) {
        failure = "the robot config loads, but the simulation could not start: " + cause;
    }

    /** The configuration's name: the file name, without {@code .json}, the builder must save. */
    String name() {
        String file = robot.file().getFileName().toString();
        return file.endsWith(".json") ? file.substring(0, file.length() - ".json".length()) : file;
    }
}

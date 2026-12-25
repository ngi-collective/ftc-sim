package org.ngicollective.ftcsim.sim;

import java.util.Map;

/**
 * Where a robot keeps the balls it has collected: what takes them in, what sends them on to the
 * flywheel, and how many fit.
 *
 * <p>The {@code storage} block inside {@code intake}. Without it a robot's intake mouth removes
 * every ball it touches for good; with it those balls are kept, in the order they came in, until
 * the feeder releases them. See {@code docs/adr/0010-held-balls-leave-the-world.md}.</p>
 */
public final class StorageConfig {

    /** Manual G407's limit on how many SCORING ELEMENTS a ROBOT may CONTROL, and the default. */
    private static final int DEFAULT_CAPACITY = 4;

    private final String intakeDevice;
    private final String feederDevice;
    private final String launcher;
    private final int capacity;
    private final double secondsPerBall;

    private StorageConfig(String intakeDevice, String feederDevice, String launcher, int capacity,
                          double secondsPerBall) {
        this.intakeDevice = intakeDevice;
        this.feederDevice = feederDevice;
        this.launcher = launcher;
        this.capacity = capacity;
        this.secondsPerBall = secondsPerBall;
    }

    static StorageConfig from(ConfigJson json, Map<String, MotorConfig> motors,
                              Map<String, ServoConfig> servos,
                              Map<String, LauncherConfig> launchers) {
        String launcher = json.string("launcher");
        if (!launchers.containsKey(launcher)) {
            throw new IllegalArgumentException(json.source() + ": \"storage\" feeds the launcher \""
                    + launcher + "\", which is not one of this robot's launchers "
                    + launchers.keySet());
        }
        int capacity = DEFAULT_CAPACITY;
        if (json.names().contains("capacity")) {
            double declared = json.positive("capacity");
            capacity = (int) declared;
            if (capacity != declared) {
                throw new IllegalArgumentException(json.source() + ": \"capacity\" is " + declared
                        + ", and a robot holds a whole number of balls");
            }
        }
        return new StorageConfig(
                spinning(json, "intakeDevice", motors, servos),
                spinning(json, "feederDevice", motors, servos),
                launcher,
                capacity,
                json.positive("secondsPerBall"));
    }

    /** The device named by {@code field}, which has to be one that can be left running. */
    private static String spinning(ConfigJson json, String field, Map<String, MotorConfig> motors,
                                   Map<String, ServoConfig> servos) {
        String name = json.string(field);
        ServoConfig servo = servos.get(name);
        if (motors.containsKey(name) || (servo != null && servo.continuous())) {
            return name;
        }
        throw new IllegalArgumentException(json.source() + ": \"" + field + "\" is \"" + name
                + "\", which is " + (servo == null ? "not one of this robot's motors or servos"
                        : "a positional servo and cannot be left running")
                + "; use a motor or a continuous servo");
    }

    /** The motor or continuous servo that has to be running inward for a ball to be collected. */
    public String intakeDevice() {
        return intakeDevice;
    }

    /** The motor or continuous servo that sends held balls to the flywheel while it runs. */
    public String feederDevice() {
        return feederDevice;
    }

    /** The motor whose launcher the held balls are fed to. */
    public String launcher() {
        return launcher;
    }

    /** How many balls fit. A full robot collects no more. */
    public int capacity() {
        return capacity;
    }

    /** Seconds between one ball leaving and the next, with the feeder running. */
    public double secondsPerBall() {
        return secondsPerBall;
    }
}

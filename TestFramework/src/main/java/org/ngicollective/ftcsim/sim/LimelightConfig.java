package org.ngicollective.ftcsim.sim;

/**
 * A Limelight 3A bolted to the robot, as a {@code robot-config} file's {@code limelight} block
 * describes it.
 *
 * <p>The mount uses the same six numbers, in the same frame, as the webcam's: forward, left and up
 * from the floor at the centre of the robot, with pitch positive when the camera looks up.</p>
 *
 * <p>The frame size and rate stand in for the resolution chosen in the Limelight's web page. They
 * are optional, and default to 640x480 at 50 frames a second.</p>
 */
public final class LimelightConfig {

    private final String name;
    private final CameraMount mount;
    private final int width;
    private final int height;
    private final double framesPerSecond;

    public LimelightConfig(String name, CameraMount mount, int widthPixels, int heightPixels,
                           double framesPerSecond) {
        if (widthPixels <= 0 || heightPixels <= 0) {
            throw new IllegalArgumentException("a Limelight's frame must have a positive size; got "
                    + widthPixels + "x" + heightPixels);
        }
        if (!(framesPerSecond > 0.0)) {
            throw new IllegalArgumentException(
                    "a Limelight's frame rate must be positive; got " + framesPerSecond);
        }
        this.name = name;
        this.mount = mount;
        this.width = widthPixels;
        this.height = heightPixels;
        this.framesPerSecond = framesPerSecond;
    }

    /** A Limelight at its 640x480, 50 frames a second setting. */
    public static LimelightConfig at(String name, CameraMount mount) {
        return new LimelightConfig(name, mount, 640, 480, 50.0);
    }

    static LimelightConfig from(ConfigJson json) {
        return new LimelightConfig(
                json.string("name"),
                new CameraMount(
                        json.number("forwardMetres"),
                        json.number("leftMetres"),
                        json.positive("heightMetres"),
                        json.number("yawDegrees"),
                        json.number("pitchDegrees"),
                        json.number("rollDegrees")),
                (int) optional(json, "widthPixels", 640),
                (int) optional(json, "heightPixels", 480),
                optional(json, "framesPerSecond", 50.0));
    }

    private static double optional(ConfigJson json, String key, double otherwise) {
        return json.names().contains(key) ? json.positive(key) : otherwise;
    }

    /** The name an OpMode looks the Limelight up by. */
    public String name() {
        return name;
    }

    public CameraMount mount() {
        return mount;
    }

    public int widthPixels() {
        return width;
    }

    public int heightPixels() {
        return height;
    }

    public double framesPerSecond() {
        return framesPerSecond;
    }
}

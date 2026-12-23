package org.ngicollective.ftcsim.sim;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/**
 * Whether there is a robot to simulate, and where a new one is written: the one place that answers
 * "is there a valid robot configuration?" and the load and save behind a config builder.
 *
 * <p><b>The entry point is {@link #check()}</b>, and {@link #exists()} is its yes-or-no. Present
 * means the file is there <em>and</em> {@link RobotConfig#load} accepts it, through the same strict
 * loader the simulator drives from. A file that is there but cannot become a robot is not a
 * robot, so whatever is wrong with it &mdash; not JSON, the wrong version, a required block
 * missing, a wheel radius of zero &mdash; comes back as absent, with the loader's own message as
 * the {@linkplain Check#problem() reason}. Nothing here throws for a missing or broken file. A
 * startup that asks "should I open the builder?" gets an answer, never an exception.</p>
 *
 * <p>No UI and no dashboard types: this sits in {@code TestFramework} beside {@link SimConfigFiles}
 * so that startup code, the dashboard backend and a plain unit test can all call it.</p>
 *
 * <p><b>Saving is text in, text out.</b> {@link #save(String)} writes the caller's JSON byte for
 * byte and {@link #loadJson()} gives the same bytes back. Nothing is parsed and re-serialised on
 * the way, so formatting, key order and every block survive a round trip, including blocks this
 * build does not model. That is the same reason {@link RobotConfigFile} edits text surgically
 * rather than going through Gson. A save is validated first and refused if it would not load,
 * leaving the file that was there untouched, and the write itself goes through a temporary file
 * and a rename, so a crash mid-save cannot leave half a configuration behind.</p>
 *
 * <p>Files only, unlike {@link SimConfigFiles#robot(String)}. A configuration packaged into an
 * APK is not something the builder can write, and treating it as present would hide the builder
 * from a team whose working copy has no file yet. A caller that wants the packaged fallback
 * already has {@code SimConfigFiles}.</p>
 */
public final class RobotConfigStore {

    private static final String EXTENSION = ".json";

    private final Path file;

    /**
     * The configuration {@code <directory>/<name>.json}.
     *
     * @param directory where configurations live, created by the first {@link #save} if absent
     * @param name      the file's name without {@code .json}, as {@link SimConfigFiles} takes it
     */
    public RobotConfigStore(Path directory, String name) {
        if (name == null || name.trim().isEmpty()
                || name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw new IllegalArgumentException("not a configuration name: \"" + name + "\"");
        }
        this.file = directory.toAbsolutePath().normalize().resolve(name + EXTENSION);
    }

    /**
     * The configuration {@code robot-config/<name>.json} under the working directory, which is the
     * file {@link SimConfigFiles#robot(String)} reads first: TeamCode's, for the dashboard and the
     * unit tests.
     */
    public static RobotConfigStore standard(String name) {
        return new RobotConfigStore(SimConfigFiles.directory(), name);
    }

    /** The file this reads and writes, absolute, whether or not it exists yet. */
    public Path file() {
        return file;
    }

    /**
     * Whether there is a valid robot configuration: present and loadable. Never throws for a
     * missing or malformed file.
     */
    public boolean exists() {
        return check().present();
    }

    /**
     * Reads the file through {@link RobotConfig#load} and reports what it found: the robot, or why
     * there is none. A file that is missing, unreadable or rejected by the loader is absent.
     *
     * <p>Read afresh on every call, like the simulator's own INIT, so a save or a hand edit is
     * seen at once.</p>
     */
    public Check check() {
        if (!Files.isRegularFile(file)) {
            return new Check(null, "no robot configuration at " + file);
        }
        try {
            return new Check(RobotConfig.load(file), null);
        } catch (RuntimeException unreadable) {
            return new Check(null, describe(unreadable));
        }
    }

    /** The robot, or empty when {@link #check()} finds none. */
    public Optional<RobotConfig> load() {
        return Optional.ofNullable(check().config);
    }

    /**
     * The file's text exactly as written, or empty when there is no file.
     *
     * <p>Not validated. An editor opening a broken configuration needs the broken text in order
     * to fix it, so whether it loads is {@link #check()}'s question, not this method's.</p>
     *
     * @throws UncheckedIOException if the file is there but cannot be read
     */
    public Optional<String> loadJson() {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    /**
     * Writes {@code json} as the robot configuration, after checking that it loads.
     *
     * <p>Validated by loading it from a temporary file beside the real one, so the check is the
     * loader's own and every message names the field at fault. Then that same temporary file is
     * renamed over the real one, so the bytes that were validated are the bytes that land.</p>
     *
     * @return the robot {@code json} describes
     * @throws IllegalArgumentException if {@code json} is not a configuration the simulator can
     *     load; the file already there, if any, is left exactly as it was
     * @throws UncheckedIOException if the directory or file cannot be written
     */
    public RobotConfig save(String json) {
        if (json == null) {
            throw new IllegalArgumentException("a robot configuration cannot be null");
        }
        Path directory = file.getParent();
        Path staged = null;
        try {
            Files.createDirectories(directory);
            staged = Files.createTempFile(directory, "." + file.getFileName(), ".saving");
            Files.write(staged, json.getBytes(StandardCharsets.UTF_8));

            RobotConfig config;
            try {
                config = RobotConfig.load(staged);
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("not saved to " + file + ": "
                        + describe(invalid).replace(staged.toString(), file.toString()), invalid);
            }
            replace(staged, file);
            staged = null;
            return config;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot save the robot configuration to " + file, e);
        } finally {
            if (staged != null) {
                try {
                    Files.deleteIfExists(staged);
                } catch (IOException ignored) {
                    // A stray hidden temporary file is untidy, not wrong; the save's own outcome
                    // is what the caller needs to hear about.
                }
            }
        }
    }

    private static void replace(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException notOnThisFileSystem) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String describe(RuntimeException e) {
        String message = e.getMessage();
        return message == null ? e.getClass().getSimpleName() : message;
    }

    /** What {@link #check()} found: the robot, or why there is none. */
    public static final class Check {

        private final RobotConfig config;
        private final String problem;

        Check(RobotConfig config, String problem) {
            this.config = config;
            this.problem = problem;
        }

        /** True only when the file is there and loads. */
        public boolean present() {
            return config != null;
        }

        /** The robot when {@link #present()}, otherwise null. */
        public RobotConfig config() {
            return config;
        }

        /** Why there is no robot, fit to show a person, or null when {@link #present()}. */
        public String problem() {
            return problem;
        }

        @Override
        public String toString() {
            return present() ? "present: " + config.name() : "absent: " + problem;
        }
    }
}

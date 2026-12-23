package org.ngicollective.ftcsim.dashboard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import org.ngicollective.ftcsim.sim.RobotConfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Whole robot descriptions on disk, for the dashboard's config builder.
 *
 * <p>The builder edits a robot as one document, so this reads and writes one document per name:
 * {@code <directory>/<name>.json}, the same files {@code SimConfigFiles.robot} loads. Unlike
 * {@link LayoutStore} it is not schema-blind. A layout is a picture, but a robot description is
 * what the simulator drives from, so a save goes through {@link RobotConfig#load} before it may
 * replace anything. A document the loader refuses is reported with the loader's own message, and
 * the file on disk is left as it was.</p>
 *
 * <p>This is the minimal persistence interface the builder page needs. The broader
 * existence-check and load/save service is a separate piece of work, and when it lands this class
 * should delegate to it rather than keep its own copy of the rules.</p>
 */
public final class RobotConfigStore {

    /** The same whitelist as {@link LayoutStore}: safe as a file name, readable as a git path. */
    private static final Pattern LEGAL_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 _-]{0,39}");

    private static final String EXTENSION = ".json";

    /**
     * Shares the directory with the robots but is not one. Listing it would offer the builder a
     * document that can never load as a robot, and saving over it would replace the field.
     */
    private static final String FIELD_NAME = "field";

    private final Path directory;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

    public RobotConfigStore(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    /** Where the files live, for the UI to tell the user what to commit. */
    public Path directory() {
        return directory;
    }

    /**
     * Robot description names, alphabetically. Always an {@link ArrayList}, for the reason given
     * on {@link LayoutStore#list()}.
     */
    public List<String> list() {
        if (!Files.isDirectory(directory)) {
            return new ArrayList<>();
        }
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory, "*" + EXTENSION)) {
            for (Path entry : entries) {
                String fileName = entry.getFileName().toString();
                String name = fileName.substring(0, fileName.length() - EXTENSION.length());
                if (!FIELD_NAME.equals(name) && Files.isRegularFile(entry)) {
                    names.add(name);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + directory, e);
        }
        Collections.sort(names);
        return names;
    }

    /**
     * The document saved under this name, as written. Not validated: a file that no longer loads
     * is exactly the one someone opens the builder to fix.
     */
    public JsonElement read(String name) {
        Path file = fileFor(name);
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("no robot config named \"" + name + "\"");
        }
        try {
            String contents = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            // Gson here is whatever RobotCore drags in (2.8.0), which has no static parseString.
            JsonElement document = new JsonParser().parse(contents);
            // The builder can only show an object; anything else is reported, so it can start over.
            if (!document.isJsonObject()) {
                throw new IllegalArgumentException("\"" + name + "\" is not a JSON object");
            }
            return document;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    /**
     * Validates a robot description and, if it loads, writes it in place of any file of the same
     * name.
     *
     * <p>Written to a temporary file beside the target, loaded from there, and then moved over the
     * target. So the file the simulator reads at its next INIT is never half-written and never
     * something the loader refuses.</p>
     *
     * @return the file written, so the UI can name the path a user has to commit
     * @throws IllegalArgumentException with the loader's message if the document is not a robot
     *     this build can simulate
     */
    public Path save(String name, JsonElement config) {
        Path file = fileFor(name);
        if (config == null || !config.isJsonObject()) {
            throw new IllegalArgumentException("a robot config must be a JSON object");
        }
        Path staged = null;
        try {
            Files.createDirectories(directory);
            staged = Files.createTempFile(directory, "." + name + "-", EXTENSION + ".tmp");
            // Trailing newline: these files are meant to be read and diffed in a pull request.
            Files.write(staged, (gson.toJson(config) + "\n").getBytes(StandardCharsets.UTF_8));
            try {
                RobotConfig.load(staged);
            } catch (RuntimeException refused) {
                // The temporary path is meaningless to the person reading this; name the robot.
                String reason = String.valueOf(refused.getMessage()).replace(staged.toString(),
                        name + EXTENSION);
                throw new IllegalArgumentException("not saved, \"" + name + "\" would not load: "
                        + reason, refused);
            }
            moveInto(staged, file);
            staged = null;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        } finally {
            if (staged != null) {
                try {
                    Files.deleteIfExists(staged);
                } catch (IOException ignored) {
                    // A stray dotfile is not worth masking the real failure over.
                }
            }
        }
        return file;
    }

    private static void moveInto(Path staged, Path file) throws IOException {
        try {
            Files.move(staged, file, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(staged, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * The file a name maps to, from a whitelist rather than escaping, for the reason given on
     * {@link LayoutStore}: "../../build.gradle" must not be a legal name. {@code field} is refused
     * too, because that file is the field and not a robot.
     */
    private Path fileFor(String name) {
        if (name == null || !LEGAL_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a robot config name must be letters, digits, "
                    + "spaces, \"-\" or \"_\" (up to 40 characters); got \"" + name + "\"");
        }
        // Any case: on a case-insensitive filesystem "Field.json" is "field.json".
        if (FIELD_NAME.equalsIgnoreCase(name)) {
            throw new IllegalArgumentException("\"field\" is the field description, not a robot");
        }
        return directory.resolve(name + EXTENSION);
    }
}

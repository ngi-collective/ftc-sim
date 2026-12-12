package org.ngicollective.ftcsim.sim;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Whether there is a robot to simulate, and putting one there.
 */
class RobotConfigStoreTest {

    /** The smallest robot the loader accepts: every required block, one motor, nothing optional. */
    static final String VALID = "{\n"
            + "  \"version\": 1,\n"
            + "  \"name\": \"Fixture\",\n"
            + "  \"chassis\": { \"widthMetres\": 0.38, \"lengthMetres\": 0.40,"
            + " \"heightMetres\": 0.05, \"deckHeightMetres\": 0.105, \"massKilograms\": 14.0 },\n"
            + "  \"drivetrain\": { \"type\": \"mecanum\", \"wheelRadiusMetres\": 0.048,"
            + " \"gearRatio\": 1.0, \"trackWidthMetres\": 0.32, \"wheelBaseMetres\": 0.29,"
            + " \"strafeEfficiency\": 0.8, \"gripCoefficient\": 0.9 },\n"
            + "  \"imu\": { \"name\": \"imu\" },\n"
            + "  \"camera\": { \"name\": \"Webcam 1\", \"forwardMetres\": 0.16, \"leftMetres\": 0.0,"
            + " \"yawDegrees\": 0.0, \"pitchDegrees\": 35.0, \"rollDegrees\": 0.0,"
            + " \"framesPerSecond\": 30.0 },\n"
            + "  \"motors\": {\n"
            + "    \"FL\": { \"role\": \"frontLeft\", \"mirrored\": true, \"rpm\": 312.0,"
            + " \"ticksPerRevolution\": 537.7 }\n"
            + "  }\n"
            + "}\n";

    @TempDir
    Path configDirectory;

    private Path file() {
        return configDirectory.resolve("robot.json");
    }

    private void write(String text) throws IOException {
        Files.write(file(), text.getBytes(UTF_8));
    }

    @Test
    void aMissingFileIsAbsentAndSaysWhere() {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        RobotConfigStore.Check check = store.check();

        assertFalse(check.present());
        assertFalse(store.exists());
        assertNotNull(check.problem());
    }

    @Test
    void aValidFileIsPresentAndLoads() throws IOException {
        write(VALID);
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        assertTrue(store.exists());
        assertNull(store.check().problem());
        assertEquals("Fixture", store.load().get().name());
    }

    /**
     * Every way a file can be there and still describe no robot the simulator can drive: not JSON,
     * empty, the wrong shape, a schema from the future, a required block missing, a number the
     * loader refuses. Each is absent, with a reason, and none of them throws.
     */
    private static final String[] MALFORMED = {
            "{ this is not json",
            "",
            "   ",
            "[1, 2, 3]",
            "\"just a string\"",
            "{}",
            "{ \"version\": 2, \"name\": \"Future\" }",
            "{ \"version\": 1, \"name\": \"No motors\" }",
    };

    @Test
    void aMalformedFileIsAbsentWithAReason() throws IOException {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");
        for (String text : MALFORMED) {
            write(text);

            RobotConfigStore.Check check = store.check();

            assertFalse(check.present(), text);
            assertFalse(store.exists(), text);
            assertNotNull(check.problem(), text);
            assertFalse(store.load().isPresent(), text);
        }
    }

    @Test
    void aFileWithABadNumberIsAbsentAndNamesTheField() throws IOException {
        write(VALID.replace("\"wheelRadiusMetres\": 0.048", "\"wheelRadiusMetres\": 0"));
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        RobotConfigStore.Check check = store.check();

        assertFalse(check.present());
        assertTrue(check.problem().contains("wheelRadiusMetres"), check.problem());
    }

    @Test
    void aDirectoryWhereTheFileShouldBeIsAbsent() throws IOException {
        Files.createDirectory(file());
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        assertFalse(store.exists());
        assertFalse(store.load().isPresent());
    }

    @Test
    void aMissingDirectoryIsAbsent() {
        RobotConfigStore store = new RobotConfigStore(configDirectory.resolve("nowhere"), "robot");

        assertFalse(store.exists());
        assertFalse(store.load().isPresent());
    }

    @Test
    void savingThenLoadingGivesBackTheSameBytes() {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        RobotConfig saved = store.save(VALID);

        assertEquals("Fixture", saved.name());
        assertTrue(store.exists());
        assertEquals(VALID, store.loadJson().get());
        assertEquals("Fixture", store.load().get().name());
    }

    /**
     * The team's real file, every optional block included: launchers, servos, sensors. Bytes are
     * the strongest statement of "no data loss" there is, and the parsed robot is checked too so
     * that a store which wrote the text but read something else back would still fail.
     */
    @Test
    void theExampleRobotRoundTripsWithEveryBlockIntact() throws IOException {
        Path example = Paths.get("..", "TeamCode", "robot-config", "example.json");
        assertTrue(Files.isRegularFile(example), "the fixture moved: " + example.toAbsolutePath());
        String text = new String(Files.readAllBytes(example), UTF_8);
        RobotConfig original = RobotConfig.load(example);
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        store.save(text);
        RobotConfig reloaded = store.load().get();

        assertEquals(text, store.loadJson().get());
        assertEquals(original.name(), reloaded.name());
        assertEquals(original.motors().keySet(), reloaded.motors().keySet());
        assertEquals(original.launchers().keySet(), reloaded.launchers().keySet());
        assertEquals(original.servos().keySet(), reloaded.servos().keySet());
        assertEquals(original.sensors().keySet(), reloaded.sensors().keySet());
        assertEquals(original.camera().mount(), reloaded.camera().mount());
        assertEquals(original.drivetrain().wheelRadiusMetres(),
                reloaded.drivetrain().wheelRadiusMetres());
    }

    @Test
    void savingReplacesAnEarlierConfiguration() {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");
        store.save(VALID);
        String renamed = VALID.replace("\"Fixture\"", "\"Renamed\"");

        store.save(renamed);

        assertEquals(renamed, store.loadJson().get());
        assertEquals("Renamed", store.load().get().name());
    }

    @Test
    void savingCreatesTheDirectory() {
        RobotConfigStore store =
                new RobotConfigStore(configDirectory.resolve("robot-config"), "robot");

        store.save(VALID);

        assertTrue(store.exists());
    }

    /**
     * A config that will not load is refused before anything touches the disk. The robot drives
     * from this file on the next INIT, so overwriting a working one with a broken one would cost a
     * team its robot for the sake of a typo in an editor.
     */
    @Test
    void savingSomethingInvalidThrowsAndLeavesTheOldFileAlone() {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");
        store.save(VALID);

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> store.save(VALID.replace("\"motors\"", "\"motorz\"")));

        assertTrue(refused.getMessage().contains("motors"), refused.getMessage());
        assertEquals(VALID, store.loadJson().get());
    }

    @Test
    void savingSomethingInvalidWhenNothingIsThereCreatesNothing() throws IOException {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        assertThrows(IllegalArgumentException.class, () -> store.save("{ not json"));

        assertFalse(Files.exists(file()));
        try (java.util.stream.Stream<Path> left = Files.list(configDirectory)) {
            assertEquals(0, left.count(), "no temporary file left behind");
        }
    }

    @Test
    void theRawTextOfAMissingConfigIsEmpty() {
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        assertFalse(store.loadJson().isPresent());
    }

    /** An editor opening a broken file needs its text to fix it, so raw text is not validated. */
    @Test
    void theRawTextOfAMalformedConfigIsStillReadable() throws IOException {
        write("{ broken");
        RobotConfigStore store = new RobotConfigStore(configDirectory, "robot");

        assertEquals("{ broken", store.loadJson().get());
    }

    /** The builder may pass a name a person typed; it must not become a path out of the folder. */
    @Test
    void aNameThatIsAPathIsRefused() {
        for (String name : new String[] {"", " ", "../escape", "a/b", "a\\b", null}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new RobotConfigStore(configDirectory, name), String.valueOf(name));
        }
    }

    @Test
    void theStandardStoreIsTheFileTheSimulatorReadsFirst() {
        RobotConfigStore store = RobotConfigStore.standard("example");

        assertEquals(SimConfigFiles.directory().resolve("example.json"), store.file());
    }

    @Test
    void aPresentCheckCarriesTheRobot() throws IOException {
        write(VALID);

        RobotConfigStore.Check check = new RobotConfigStore(configDirectory, "robot").check();

        assertEquals("Fixture", check.config().name());
        assertEquals("present: Fixture", check.toString());
    }
}

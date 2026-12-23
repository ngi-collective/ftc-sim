package org.ngicollective.ftcsim.dashboard;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ngicollective.ftcsim.sim.RobotConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Robot descriptions on disk, as the config builder saves them: what is saved must load, must come
 * back as it was sent, and must never replace a good file with a bad one.
 */
class RobotConfigStoreTest {

    @TempDir
    Path directory;

    /** The example robot, read straight from TeamCode so the test tracks the real schema. */
    private static JsonObject example() throws Exception {
        Path file = Paths.get("..", "TeamCode", "robot-config", "example.json");
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return new JsonParser().parse(text).getAsJsonObject();
    }

    /** Gson 2.8.0, which RobotCore brings, has no {@code JsonObject.keySet}. */
    private static java.util.Set<String> keys(JsonObject object) {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (java.util.Map.Entry<String, JsonElement> entry : object.entrySet()) {
            keys.add(entry.getKey());
        }
        return keys;
    }

    @Test
    void savesAWholeRobotThatReadsBackUnchangedAndLoadsAsARobot() throws Exception {
        RobotConfigStore store = new RobotConfigStore(directory);
        JsonObject robot = example();

        Path written = store.save("comp bot", robot);

        assertEquals(directory.resolve("comp bot.json"), written);
        assertEquals(robot, store.read("comp bot"));
        RobotConfig loaded = RobotConfig.load(written);
        assertEquals(robot.get("name").getAsString(), loaded.name());
        assertEquals(keys(robot.getAsJsonObject("motors")), loaded.motors().keySet());
        assertEquals(keys(robot.getAsJsonObject("servos")), loaded.servos().keySet());
        assertEquals(keys(robot.getAsJsonObject("sensors")), loaded.sensors().keySet());
    }

    @Test
    void refusesARobotThatWouldNotLoadAndLeavesTheFileThatWasThere() throws Exception {
        RobotConfigStore store = new RobotConfigStore(directory);
        JsonObject good = example();
        store.save("comp bot", good);

        JsonObject broken = example();
        broken.getAsJsonObject("motors").getAsJsonObject("FL").remove("rpm");
        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class, () -> store.save("comp bot", broken));

        // The loader's reason, naming the robot rather than a temporary file nobody has heard of.
        assertTrue(refused.getMessage().contains("rpm"), refused.getMessage());
        assertTrue(refused.getMessage().contains("comp bot.json"), refused.getMessage());
        assertFalse(refused.getMessage().contains(".tmp"), refused.getMessage());
        assertEquals(good, store.read("comp bot"));
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(1, files.count(), "no temporary file left behind");
        }
    }

    @Test
    void refusesARobotWithNoMotorsBecauseTheSimulatorCannotDriveIt() throws Exception {
        JsonObject robot = example();
        robot.add("motors", new JsonObject());
        robot.remove("launchers");

        assertThrows(IllegalArgumentException.class,
                () -> new RobotConfigStore(directory).save("empty", robot));
        assertFalse(Files.exists(directory.resolve("empty.json")));
    }

    @Test
    void listsRobotsButNotTheFieldWhichSharesTheirDirectory() throws Exception {
        RobotConfigStore store = new RobotConfigStore(directory);
        store.save("b", example());
        store.save("a", example());
        Files.write(directory.resolve("field.json"),
                "{ \"version\": 1 }".getBytes(StandardCharsets.UTF_8));

        assertEquals(Arrays.asList("a", "b"), store.list());
        assertThrows(IllegalArgumentException.class, () -> store.read("field"));
        assertThrows(IllegalArgumentException.class, () -> store.save("field", example()));
        // "Field.json" is "field.json" on a case-insensitive filesystem.
        assertThrows(IllegalArgumentException.class, () -> store.save("Field", example()));
    }

    @Test
    void readsAFileThatNoLongerLoadsSoTheBuilderCanFixIt() throws Exception {
        Files.write(directory.resolve("old.json"),
                "{ \"version\": 1, \"name\": \"Old\" }".getBytes(StandardCharsets.UTF_8));

        JsonElement read = new RobotConfigStore(directory).read("old");

        assertEquals("Old", read.getAsJsonObject().get("name").getAsString());
    }

    @Test
    void refusesToReadAFileThatIsNotAnObjectSoTheBuilderStartsOver() throws Exception {
        Files.write(directory.resolve("list.json"), "[]".getBytes(StandardCharsets.UTF_8));

        assertThrows(IllegalArgumentException.class,
                () -> new RobotConfigStore(directory).read("list"));
    }

    @Test
    void anEmptyOrMissingDirectoryListsNothing() {
        assertTrue(new RobotConfigStore(directory.resolve("not-created-yet")).list().isEmpty());
    }

    @Test
    void namesThatEscapeTheDirectoryAreRefused() {
        RobotConfigStore store = new RobotConfigStore(directory);
        assertThrows(IllegalArgumentException.class, () -> store.read("../../build.gradle"));
        assertThrows(IllegalArgumentException.class, () -> store.save("../x", new JsonObject()));
        assertThrows(IllegalArgumentException.class, () -> store.read("missing"));
    }
}

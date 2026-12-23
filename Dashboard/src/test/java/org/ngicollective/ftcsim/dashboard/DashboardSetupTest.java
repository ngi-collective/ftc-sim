package org.ngicollective.ftcsim.dashboard;

import com.google.gson.JsonObject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ngicollective.ftcsim.dashboard.protocol.Alliance;
import org.ngicollective.ftcsim.dashboard.protocol.Envelope;
import org.ngicollective.ftcsim.dashboard.protocol.OpModeInfo;
import org.ngicollective.ftcsim.dashboard.protocol.OpModeStatus;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A dashboard started with no robot config: it waits on the config builder, and a save starts it.
 *
 * <p>Over the protocol seam, with the real session's backend a {@link FakeDashboardBackend} the
 * starter hands over, so what is asserted is what every browser hears and which backend a request
 * reaches before and after the switch.</p>
 */
class DashboardSetupTest {

    @TempDir
    Path robotConfigDirectory;

    @TempDir
    Path layoutDirectory;

    private final FakeDashboardBackend real = new FakeDashboardBackend();
    private final List<Envelope> pushed = new ArrayList<>();
    private int starts;

    private DashboardProtocol waiting() {
        DashboardSetup setup = new DashboardSetup(
                new org.ngicollective.ftcsim.sim.RobotConfigStore(robotConfigDirectory, "example"),
                () -> {
                    starts++;
                    return new DashboardSession(real, null, null);
                });
        DashboardProtocol protocol = new DashboardProtocol(
                new SetupDashboardBackend(setup.name()), new LayoutStore(layoutDirectory),
                new RobotConfigStore(robotConfigDirectory), setup, null);
        protocol.subscribe(pushed::add);
        return protocol;
    }

    private static String exampleRobot() throws Exception {
        return new String(Files.readAllBytes(
                Paths.get("..", "TeamCode", "robot-config", "example.json")),
                StandardCharsets.UTF_8);
    }

    private static String save(String name, String config) {
        return "{\"namespace\":\"config\",\"type\":\"save\",\"payload\":"
                + "{\"name\":\"" + name + "\",\"config\":" + config + "}}";
    }

    private static JsonObject setupOf(Envelope list) {
        assertEquals("config/list", list.namespace + "/" + list.type);
        JsonObject payload = list.payload.getAsJsonObject();
        assertTrue(payload.has("setup"), "setup is present-and-null, never omitted");
        return payload.get("setup").isJsonNull() ? null : payload.getAsJsonObject("setup");
    }

    private static List<String> routes(List<Envelope> envelopes) {
        List<String> routes = new ArrayList<>();
        for (Envelope envelope : envelopes) {
            routes.add(envelope.namespace + "/" + envelope.type);
        }
        return routes;
    }

    @Test
    void withNoConfigTheListSaysTheSessionIsWaitingAndForWhichFile() {
        JsonObject setup = setupOf(waiting().configListEnvelope());

        assertEquals("example", setup.get("name").getAsString());
        assertTrue(setup.get("problem").getAsString().contains("no robot configuration"),
                setup.toString());
    }

    @Test
    void aMalformedConfigIsTreatedAsAbsentAndSaysWhatIsWrong() throws Exception {
        Files.write(robotConfigDirectory.resolve("example.json"),
                "{ \"version\": 1, \"name\": \"half\" }".getBytes(StandardCharsets.UTF_8));

        JsonObject setup = setupOf(waiting().configListEnvelope());

        assertEquals("example", setup.get("name").getAsString());
        assertFalse(setup.get("problem").getAsString().contains("no robot configuration"),
                "a file that is there but will not load is reported by the loader's reason");
    }

    @Test
    void theWaitingGreetingClaimsNoRobot() {
        assertEquals(Arrays.asList("opmode/list", "opmode/status", "sim/status"),
                routes(waiting().greeting()));
    }

    @Test
    void aRequestThatNeedsARobotIsRefusedWithWhereToGetOne() {
        RecordedReplies replies = new RecordedReplies();
        waiting().receive("{\"namespace\":\"opmode\",\"type\":\"init\",\"payload\":"
                + "{\"className\":\"x\"}}", replies);

        assertEquals(Arrays.asList("opmode/error"), routes(replies.replied));
        assertTrue(replies.replied.get(0).payload.getAsJsonObject().get("message").getAsString()
                .contains("config builder"));
        assertNull(real.initializedOpMode);
    }

    @Test
    void savingTheNeededConfigStartsTheSessionAndEveryBrowserIsToldThenGreeted() throws Exception {
        real.opModes.add(new OpModeInfo("Drive", "", "TeleOp", "x.Drive"));
        DashboardProtocol protocol = waiting();
        RecordedReplies replies = new RecordedReplies();
        // Preferences a browser pushes on connect, while there is no robot to apply them to.
        protocol.receive("{\"namespace\":\"sim\",\"type\":\"alliance\",\"payload\":"
                + "{\"alliance\":\"blue\"}}", replies);
        protocol.receive("{\"namespace\":\"sim\",\"type\":\"time\",\"payload\":"
                + "{\"multiplier\":2,\"paused\":false}}", replies);
        assertTrue(replies.replied.isEmpty(), routes(replies.replied).toString());

        protocol.receive(save("example", exampleRobot()), replies);

        assertEquals(1, starts);
        assertEquals(Arrays.asList("config/saved"), routes(replies.replied));
        assertEquals(Arrays.asList("config/list", "opmode/list", "opmode/status", "sim/status"),
                routes(replies.broadcast));
        assertNull(setupOf(replies.broadcast.get(0)), "the wait is over");
        assertEquals("Drive", replies.broadcast.get(1).payload.getAsJsonObject()
                .getAsJsonArray("opModes").get(0).getAsJsonObject().get("name").getAsString());
        assertEquals(Alliance.BLUE, real.alliance, "the alliance carries over");
        assertEquals(2.0, real.simTimeMultiplier, 1e-9, "the clock speed carries over");

        // Requests reach the real session now, and its pushes reach every browser.
        protocol.receive("{\"namespace\":\"opmode\",\"type\":\"init\",\"payload\":"
                + "{\"className\":\"x.Drive\"}}", replies);
        assertEquals("x.Drive", real.initializedOpMode);
        real.emitStatus(new OpModeStatus("Drive", OpModeStatus.State.INIT, null));
        assertEquals("opmode/status", routes(pushed).get(pushed.size() - 1));
        assertNull(setupOf(protocol.configListEnvelope()));

        // A later save is an ordinary save: no second session.
        protocol.receive(save("example", exampleRobot()), new RecordedReplies());
        assertEquals(1, starts);
    }

    @Test
    void savingSomeOtherNameLeavesTheSessionWaiting() throws Exception {
        DashboardProtocol protocol = waiting();
        RecordedReplies replies = new RecordedReplies();

        protocol.receive(save("practice", exampleRobot()), replies);

        assertEquals(0, starts);
        assertEquals(Arrays.asList("config/list"), routes(replies.broadcast));
        assertEquals("example", setupOf(replies.broadcast.get(0)).get("name").getAsString());
    }

    @Test
    void aSessionThatCannotStartIsAnErrorAndStillWaits() throws Exception {
        DashboardSetup setup = new DashboardSetup(
                new org.ngicollective.ftcsim.sim.RobotConfigStore(robotConfigDirectory, "example"),
                () -> {
                    throw new IllegalStateException("no SimulatedRobot");
                });
        DashboardProtocol protocol = new DashboardProtocol(
                new SetupDashboardBackend(setup.name()), new LayoutStore(layoutDirectory),
                new RobotConfigStore(robotConfigDirectory), setup, null);
        RecordedReplies replies = new RecordedReplies();

        protocol.receive(save("example", exampleRobot()), replies);

        assertEquals(Arrays.asList("config/saved", "config/error"), routes(replies.replied));
        assertTrue(replies.replied.get(1).payload.getAsJsonObject().get("message").getAsString()
                .contains("no SimulatedRobot"), "the error says why");
        assertTrue(Files.exists(robotConfigDirectory.resolve("example.json")), "the save stands");
        // The file is there and loads, so the store has no problem to report; the list must still
        // say the session is waiting, and why, or the page reads the wait as over and leaves the
        // builder for a field with no OpModes on it.
        for (JsonObject wait : Arrays.asList(setupOf(replies.broadcast.get(0)),
                setupOf(protocol.configListEnvelope()))) {
            assertEquals("example", wait.get("name").getAsString());
            assertTrue(wait.get("problem").isJsonPrimitive(), wait.toString());
            assertTrue(wait.get("problem").getAsString().contains("no SimulatedRobot"),
                    wait.toString());
        }
        assertEquals(Arrays.asList("opmode/list", "opmode/status", "sim/status"),
                routes(protocol.greeting()), "still the robotless greeting");
    }

    @Test
    void aSessionThatFailedToStartStartsOnTheNextSave() throws Exception {
        boolean[] portFree = {false};
        DashboardSetup setup = new DashboardSetup(
                new org.ngicollective.ftcsim.sim.RobotConfigStore(robotConfigDirectory, "example"),
                () -> {
                    if (!portFree[0]) {
                        throw new java.net.BindException("Address already in use");
                    }
                    return new DashboardSession(real, null, null);
                });
        DashboardProtocol protocol = new DashboardProtocol(
                new SetupDashboardBackend(setup.name()), new LayoutStore(layoutDirectory),
                new RobotConfigStore(robotConfigDirectory), setup, null);

        protocol.receive(save("example", exampleRobot()), new RecordedReplies());
        assertTrue(setupOf(protocol.configListEnvelope()).get("problem").getAsString()
                .contains("Address already in use"));

        portFree[0] = true;
        RecordedReplies replies = new RecordedReplies();
        protocol.receive(save("example", exampleRobot()), replies);

        assertEquals(Arrays.asList("config/saved"), routes(replies.replied));
        assertNull(setupOf(replies.broadcast.get(0)), "the wait is over");
    }

    @Test
    void aSessionWithARobotFromTheStartNeverWaits() {
        DashboardProtocol protocol = new DashboardProtocol(real, new LayoutStore(layoutDirectory),
                new RobotConfigStore(robotConfigDirectory), null);

        assertNull(setupOf(protocol.configListEnvelope()));
    }

    private static final class RecordedReplies implements DashboardProtocol.Replies {

        final List<Envelope> replied = new ArrayList<>();
        final List<Envelope> broadcast = new ArrayList<>();

        @Override
        public void reply(Envelope envelope) {
            replied.add(envelope);
        }

        @Override
        public void broadcast(Envelope envelope) {
            broadcast.add(envelope);
        }
    }
}

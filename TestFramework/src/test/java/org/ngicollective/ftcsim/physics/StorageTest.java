package org.ngicollective.ftcsim.physics;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ngicollective.ftcsim.behavior.ImuBehaviors;
import org.ngicollective.ftcsim.camera.GameElement;
import org.ngicollective.ftcsim.camera.Structure;
import org.ngicollective.ftcsim.camera.TestBalls;
import org.ngicollective.ftcsim.hardware.FakeCRServo;
import org.ngicollective.ftcsim.hardware.FakeHardwareMap;
import org.ngicollective.ftcsim.sim.FieldConfig;
import org.ngicollective.ftcsim.sim.Pose2d;
import org.ngicollective.ftcsim.sim.RobotConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A robot that keeps the balls it collects and feeds them to its flywheel one at a time.
 *
 * <p>The mouth and the wheel share the robot's nose here, as they do on the example robot, because
 * that is the arrangement in which the two could fight over a ball.</p>
 */
class StorageTest {

    private static final double TICK = 0.02;
    private static final double SECONDS_PER_BALL = 0.2;

    private static final String MOTOR_INTAKE = "\"intakeDevice\": \"INTAKE\","
            + " \"feederDevice\": \"feeder\", \"launcher\": \"flywheel\","
            + " \"secondsPerBall\": " + SECONDS_PER_BALL;

    @TempDir
    Path configDirectory;

    private static String motor(String name, String role, boolean mirrored) {
        return "\"" + name + "\": { \"role\": \"" + role + "\", \"mirrored\": " + mirrored
                + ", \"rpm\": 312.0, \"ticksPerRevolution\": 537.7 }";
    }

    /** INTAKE is a motor mounted mirrored; roller and feeder are continuous servos. */
    private RobotConfig robot(String storage) {
        String box = "\"leftMetres\": 0.0, \"heightMetres\": 0.05, \"lengthMetres\": 0.08,"
                + " \"widthMetres\": 0.24, \"tallMetres\": 0.10 }";
        String json = "{ \"version\": 1, \"name\": \"Hopper\","
                + "\"chassis\": { \"widthMetres\": 0.38, \"lengthMetres\": 0.40,"
                + " \"heightMetres\": 0.05, \"deckHeightMetres\": 0.105, \"massKilograms\": 14.0 },"
                + "\"drivetrain\": { \"type\": \"mecanum\", \"wheelRadiusMetres\": 0.048,"
                + " \"gearRatio\": 1.0, \"trackWidthMetres\": 0.32, \"wheelBaseMetres\": 0.29,"
                + " \"strafeEfficiency\": 0.8, \"gripCoefficient\": 0.9 },"
                + "\"imu\": { \"name\": \"imu\" },"
                + "\"camera\": { \"name\": \"Webcam 1\", \"forwardMetres\": 0.16,"
                + " \"leftMetres\": 0.0, \"yawDegrees\": 0.0, \"pitchDegrees\": 35.0,"
                + " \"rollDegrees\": 0.0, \"framesPerSecond\": 30.0 },"
                + "\"motors\": {" + motor("FL", "frontLeft", false) + ","
                + motor("FR", "frontRight", false) + "," + motor("BL", "backLeft", false) + ","
                + motor("BR", "backRight", false) + "," + motor("INTAKE", "mechanism", true) + ","
                + motor("flywheel", "launcher", false) + "},"
                + "\"servos\": { \"roller\": { \"type\": \"continuous\" },"
                + " \"feeder\": { \"type\": \"continuous\" }, \"claw\": { \"type\": \"positional\" } },"
                + "\"launchers\": { \"flywheel\": { \"wheelRadiusMetres\": 0.05,"
                + " \"transferEfficiency\": 0.5, \"spinUpSeconds\": 1.0, \"exitYawDegrees\": 0.0,"
                + " \"exitPitchDegrees\": 45.0, \"mouth\": { \"forwardMetres\": 0.24, " + box + "} },"
                + "\"intake\": { \"mouth\": { \"forwardMetres\": 0.24, " + box + ","
                + " \"storage\": { " + storage + " } } }";
        Path file = configDirectory.resolve("hopper.json");
        try {
            Files.write(file, json.getBytes(UTF_8));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return RobotConfig.load(file);
    }

    private static FakeHardwareMap hardware(RobotConfig robot, FieldPhysics world) {
        FakeHardwareMap hardware = FakeHardwareMap.builder()
                .addMotor("FL").addMotor("FR").addMotor("BL").addMotor("BR")
                .addMotor("INTAKE").addMotor("flywheel")
                .addCRServo("roller").addCRServo("feeder")
                .addImu("imu", ImuBehaviors.followingChassis())
                .withDrivetrain(robot, FieldConfig.standard())
                .withMechanisms(robot)
                .build();
        hardware.motor("flywheel").state().setMaxSpeed(2000.0, 537.7);
        hardware.setPhysics(world);
        return hardware;
    }

    private static FieldPhysics ode(RobotConfig robot, List<GameElement> preloads,
                                    GameElement... balls) {
        return new OdeFieldPhysics(Arrays.asList(balls), preloads,
                Collections.<Structure>emptyList(), FieldConfig.standard(), robot);
    }

    /** A command given now turns a shaft at the end of this tick, and the world sees it on the next. */
    private static void settle(FakeHardwareMap hardware) {
        hardware.advance(TICK);
        hardware.advance(TICK);
    }

    private static List<GameElement> pollen(int count) {
        return Collections.nCopies(count, TestBalls.pollen(0.0, 0.0));
    }

    private static List<Integer> held(FieldPhysics world) {
        return new ArrayList<>(world.held().keySet());
    }

    @Test
    void aMotorIntakeCollectsOnlyWhileItRunsInward() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(0), TestBalls.pollen(0.24, 0.0));
        FakeHardwareMap hardware = hardware(robot, world);

        hardware.advance(TICK);
        assertTrue(held(world).isEmpty(), "an intake that is off collected a ball");

        // Bolted on mirrored, so positive power turns the roller outward.
        hardware.motor("INTAKE").setPower(1.0);
        settle(hardware);
        assertTrue(held(world).isEmpty(), "an intake running outward collected a ball");

        hardware.motor("INTAKE").setPower(-1.0);
        settle(hardware);
        assertEquals(Collections.singletonList(0), held(world));
        assertTrue(world.elements().isEmpty(), "a ball aboard the robot is not on the field");
        assertTrue(world.bodies().isEmpty());
        world.destroy();
    }

    @Test
    void aServoIntakeStopsCollectingWhenTheRobotIsFull() {
        RobotConfig robot = robot(MOTOR_INTAKE.replace("INTAKE", "roller") + ", \"capacity\": 2");
        FieldPhysics world = ode(robot, pollen(0), TestBalls.pollen(0.24, -0.08),
                TestBalls.pollen(0.24, 0.0), TestBalls.pollen(0.24, 0.08));
        FakeHardwareMap hardware = hardware(robot, world);

        hardware.tryGet(FakeCRServo.class, "roller").setPower(1.0);
        hardware.advance(TICK);
        hardware.advance(TICK);

        assertEquals(2, world.held().size());
        assertEquals(1, world.elements().size(), "the third ball has nowhere to go");
        world.destroy();
    }

    /**
     * With the intake left running across the same mouth, which is how a driver plays: a ball on
     * its way out must not be taken straight back in.
     */
    @Test
    void theFeederSendsBallsToTheWheelOneAtATimeInTheOrderTheyCame() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(3));
        FakeHardwareMap hardware = hardware(robot, world);
        hardware.motor("flywheel").setPower(1.0);
        hardware.motor("INTAKE").setPower(-1.0);
        hardware.advance(TICK);
        assertEquals(Arrays.asList(0, 1, 2), held(world), "nothing leaves until the feeder runs");

        hardware.tryGet(FakeCRServo.class, "feeder").setPower(1.0);
        settle(hardware);
        assertEquals(Arrays.asList(1, 2), held(world));
        assertEquals(0, world.bodies().get(0).id(), "a ball keeps its id through the robot");
        assertTrue(world.moving(), "a ball reappearing has to be published");

        int ticksPerBall = (int) Math.round(SECONDS_PER_BALL / TICK);
        for (int tick = 1; tick < ticksPerBall; tick++) {
            hardware.advance(TICK);
        }
        assertEquals(Arrays.asList(1, 2), held(world), "the second ball left early");
        hardware.advance(TICK);
        assertEquals(Collections.singletonList(2), held(world));

        BodyState first = world.bodies().get(0);
        assertTrue(first.x() > 0.5 && first.z() > 0.3,
                "the first ball should be in flight, but is at " + first.x() + ", " + first.z());
        world.destroy();
    }

    @Test
    void aBallFedToAStoppedWheelDropsOutAndHoldsUpTheRest() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(2));
        FakeHardwareMap hardware = hardware(robot, world);

        hardware.tryGet(FakeCRServo.class, "feeder").setPower(1.0);
        for (int tick = 0; tick < 50; tick++) {
            hardware.advance(TICK);
        }

        assertEquals(Collections.singletonList(1), held(world),
                "a ball sitting at the wheel leaves no room for the next");
        assertEquals(0.24, world.bodies().get(0).x(), 0.03);
        world.destroy();
    }

    @Test
    void aFedBallIsNotTakenBackUntilItHasLeftTheRobot() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(1));
        FakeHardwareMap hardware = hardware(robot, world);
        hardware.motor("INTAKE").setPower(-1.0);
        hardware.tryGet(FakeCRServo.class, "feeder").setPower(1.0);
        for (int tick = 0; tick < 10; tick++) {
            hardware.advance(TICK);
        }
        assertTrue(held(world).isEmpty(), "the intake took back a ball the feeder had let go");

        hardware.tryGet(FakeCRServo.class, "feeder").setPower(0.0);
        hardware.drive().setPose(new Pose2d(-0.5, 0.0, 0.0));
        settle(hardware);
        hardware.drive().setPose(Pose2d.ORIGIN);
        settle(hardware);
        assertEquals(1, world.held().size(), "a missed shot can be picked up again");
        world.destroy();
    }

    @Test
    void aFedBallMovesWithTheRobot() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(1));
        FakeHardwareMap hardware = hardware(robot, world);
        for (String wheel : new String[] {"FL", "FR", "BL", "BR"}) {
            hardware.motor(wheel).state().setMaxSpeed(312.0, 537.7);
            hardware.motor(wheel).setPower(0.5);
        }
        for (int tick = 0; tick < 25; tick++) {
            hardware.advance(TICK);
        }

        assertTrue(world.feed("flywheel"));
        double from = world.bodies().get(0).x();
        world.advance(TICK);
        assertEquals(world.chassis().velocity().forwardMetresPerSecond(),
                (world.bodies().get(0).x() - from) / TICK, 0.1);
        world.destroy();
    }

    /** A full robot that has driven up to a fifth ball still has to be able to shoot. */
    @Test
    void aLooseBallAtTheNoseIsThrownClearRatherThanBlockingTheQueue() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(4), TestBalls.pollen(0.24, 0.0));
        FakeHardwareMap hardware = hardware(robot, world);
        hardware.motor("flywheel").setPower(1.0);
        hardware.motor("INTAKE").setPower(-1.0);
        hardware.tryGet(FakeCRServo.class, "feeder").setPower(1.0);

        for (int tick = 0; tick < 75; tick++) {
            hardware.advance(TICK);
        }

        assertTrue(held(world).isEmpty(), "still holding " + held(world));
        world.destroy();
    }

    @Test
    void aBallIsNotFedIntoAWall() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(1));
        FakeHardwareMap hardware = hardware(robot, world);
        double wall = FieldConfig.standard().sizeMetres() / 2.0;

        hardware.drive().setPose(new Pose2d(wall - 0.201, 0.0, 0.0));
        assertFalse(world.feed("flywheel"));
        assertEquals(1, world.held().size(), "the ball has to stay aboard");

        hardware.drive().setPose(new Pose2d(wall - 0.40, 0.0, 0.0));
        assertTrue(world.feed("flywheel"));
        world.destroy();
    }

    @Test
    void aSpinningWheelLeavesABallThatWasNeverFed() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = ode(robot, pollen(0), TestBalls.pollen(0.24, 0.0));
        FakeHardwareMap hardware = hardware(robot, world);

        hardware.motor("flywheel").setPower(1.0);
        for (int tick = 0; tick < 25; tick++) {
            hardware.advance(TICK);
        }

        assertEquals(0.24, world.bodies().get(0).x(), 0.01);
        world.destroy();
    }

    @Test
    void theStillWorldKeepsTheSameQueue() {
        RobotConfig robot = robot(MOTOR_INTAKE);
        FieldPhysics world = new StillFieldPhysics(
                Collections.singletonList(TestBalls.pollen(0.24, 0.0)), pollen(1),
                FieldConfig.standard(), robot);

        world.stow(robot.intakeMouth(), 4);
        assertEquals(Arrays.asList(1, 0), held(world), "the preload was aboard first");
        assertTrue(world.feed("flywheel"));
        assertEquals(1, world.bodies().get(0).id());
        assertFalse(world.feed("flywheel"), "the first ball is still in the way");
        world.advance(TICK);
        assertTrue(world.moving());
        world.advance(TICK);
        assertFalse(world.moving());
    }

    @Test
    void aRobotStartsWithAsManyPreloadsAsItHasRoomFor() {
        FieldPhysics world = FieldPhysics.of(Collections.<GameElement>emptyList(), pollen(6),
                Collections.<Structure>emptyList(), FieldConfig.standard(), robot(MOTOR_INTAKE));

        assertEquals(4, world.held().size());
        world.destroy();
    }

    @Test
    void storageThatNamesTheWrongDeviceIsRefused() {
        assertRefused(MOTOR_INTAKE.replace("feeder\"", "claw\""), "claw", "positional");
        assertRefused(MOTOR_INTAKE.replace("INTAKE", "sweeper"), "sweeper", "motor");
        assertRefused(MOTOR_INTAKE.replace("flywheel", "FL"), "FL", "launchers");
        assertRefused(MOTOR_INTAKE + ", \"capacity\": 2.5", "2.5", "whole number");
    }

    private void assertRefused(String storage, String... mentions) {
        IllegalArgumentException refusal =
                assertThrows(IllegalArgumentException.class, () -> robot(storage));
        for (String mention : mentions) {
            assertTrue(refusal.getMessage().contains(mention), refusal.getMessage());
        }
    }
}

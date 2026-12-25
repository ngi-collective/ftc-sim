package org.ngicollective.ftcsim.physics;

import org.ngicollective.ftcsim.camera.GameElement;
import org.ngicollective.ftcsim.camera.Vec3;
import org.ngicollective.ftcsim.sim.Chassis;
import org.ngicollective.ftcsim.sim.FieldConfig;
import org.ngicollective.ftcsim.sim.LauncherConfig;
import org.ngicollective.ftcsim.sim.RobotConfig;
import org.ngicollective.ftcsim.sim.SensorConfig;
import org.ngicollective.ftcsim.sim.VolumeConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A field whose balls stay exactly where the arrangement put them.
 *
 * <p>What the simulator does when ode4j is not on the classpath. Not a stub and not a placeholder:
 * it is the behaviour this simulator had before physics existed, and it is a legitimate way to run
 * a vision test, where what matters is that a ball of a known colour is at a known place and
 * nothing is supposed to disturb it.</p>
 *
 * <p>It exists so the licence boundary can be enforced by deleting a jar rather than by trusting
 * everyone to remember. See {@link FieldPhysics} for why that matters.</p>
 */
final class StillFieldPhysics implements FieldPhysics {

    private final List<GameElement> arrangement;

    /**
     * Each ball's id, beside it in {@link #arrangement}.
     *
     * <p>Its place in the arrangement it was built from, and kept when a capture shrinks the list:
     * a body's id is its identity on the wire, and renumbering the survivors would move the wrong
     * balls in every view of the field.</p>
     */
    private final List<Integer> ids;

    /** The balls aboard the robot, next out first. */
    private final Map<Integer, GameElement> held = new LinkedHashMap<>();

    private final RobotConfig robot;

    /** Whether a ball has left or rejoined the field since the last {@link #advance}. */
    private boolean capturedSinceAdvance;

    /** Whether one was fed just before the last {@link #advance}, which it has to outlive. */
    private boolean fedBeforeAdvance;

    /**
     * The robot, or null when this hardware map declares no drivetrain.
     *
     * <p>A kinematic chassis: it goes exactly where its wheels say and cannot be shoved by
     * anything, which is the behaviour this simulator had before a solver existed. Held here
     * rather than built by the drive model so that the rule "the world owns the robot's pose"
     * holds on both implementations &mdash; the difference between them is how the robot moves,
     * not who is allowed to say where it is.</p>
     */
    private final Chassis chassis;

    StillFieldPhysics(List<GameElement> arrangement, FieldConfig field, RobotConfig robot) {
        this(arrangement, Collections.<GameElement>emptyList(), field, robot);
    }

    StillFieldPhysics(List<GameElement> arrangement, List<GameElement> preloads,
                      FieldConfig field, RobotConfig robot) {
        this.robot = robot;
        this.arrangement = new ArrayList<>(arrangement);
        this.ids = new ArrayList<>(arrangement.size());
        for (int id = 0; id < arrangement.size(); id++) {
            ids.add(id);
        }
        for (GameElement preload : preloads) {
            held.put(arrangement.size() + held.size(), preload);
        }
        this.chassis = robot == null ? null : Chassis.kinematic(robot, field);
    }

    /**
     * Steps the robot, and nothing else: there is nothing here that can move on its own.
     *
     * <p>The chassis is stepped from here rather than from the drive model because the world is
     * what owns the clock, and one world stepped from two places is two clocks.</p>
     */
    @Override
    public void advance(double seconds) {
        if (seconds < 0.0) {
            throw new IllegalArgumentException("cannot advance physics backwards");
        }
        capturedSinceAdvance = fedBeforeAdvance;
        fedBeforeAdvance = false;
        if (chassis != null) {
            chassis.step(seconds);
        }
    }

    @Override
    public Chassis chassis() {
        return chassis;
    }

    @Override
    public List<GameElement> elements() {
        // A view, not a copy: capture removes from the arrangement, and a caller holding this
        // list must not be able to.
        return Collections.unmodifiableList(arrangement);
    }

    @Override
    public List<BodyState> bodies() {
        List<BodyState> resting = new ArrayList<>(arrangement.size());
        for (int i = 0; i < arrangement.size(); i++) {
            Vec3 centre = arrangement.get(i).centre();
            resting.add(new BodyState(ids.get(i), centre.x(), centre.y(), centre.z(),
                    0.0, 0.0, 0.0, 1.0));
        }
        return Collections.unmodifiableList(resting);
    }

    /**
     * Nothing, because nothing here can turn: a HIVE without a solver holds whatever state its
     * scenario staged it in, which is the same deal the balls get.
     */
    @Override
    public List<PivotState> pivots() {
        return Collections.emptyList();
    }

    /**
     * Only on the tick a ball was captured, since nothing else here can move. Which is also what
     * keeps this cheap: the dashboard publishes body frames only while something is moving, so a
     * session on this implementation sends its arrangement once and then says nothing more about
     * it until a ball leaves the field.
     */
    @Override
    public boolean moving() {
        return capturedSinceAdvance;
    }

    /**
     * Still answered, and exactly, because a robot can drive up to a ball that cannot move.
     *
     * <p>Which makes a session without ode4j more useful than it sounds: an intake that cannot
     * actually pick anything up still knows when a ball is in its mouth, so an OpMode's decisions
     * can be tested even where its mechanism's effects cannot.</p>
     */
    @Override
    public List<GameElement> touching(VolumeConfig volume) {
        if (chassis == null) {
            return Collections.emptyList();
        }
        List<GameElement> found = new ArrayList<>(2);
        for (GameElement element : arrangement) {
            if (RobotFrame.touches(chassis.pose(), volume, element.centre(),
                    element.radiusMetres())) {
                found.add(element);
            }
        }
        return Collections.unmodifiableList(found);
    }

    /**
     * A ball the robot drives over is removed, even without a solver: the mouth's containment is
     * pure arithmetic, and nothing here needs momentum for that.
     */
    @Override
    public List<GameElement> capture(VolumeConfig volume) {
        if (chassis == null) {
            return Collections.emptyList();
        }
        List<GameElement> captured = new ArrayList<>(2);
        for (int i = arrangement.size() - 1; i >= 0; i--) {
            GameElement element = arrangement.get(i);
            if (RobotFrame.touches(chassis.pose(), volume, element.centre(),
                    element.radiusMetres())) {
                captured.add(element);
                arrangement.remove(i);
                ids.remove(i);
            }
        }
        capturedSinceAdvance |= !captured.isEmpty();
        return Collections.unmodifiableList(captured);
    }

    @Override
    public void stow(VolumeConfig mouth, int capacity) {
        if (chassis == null) {
            return;
        }
        for (int i = 0; i < arrangement.size() && held.size() < capacity; ) {
            GameElement element = arrangement.get(i);
            if (RobotFrame.touches(chassis.pose(), mouth, element.centre(),
                    element.radiusMetres())) {
                held.put(ids.remove(i), element);
                arrangement.remove(i);
                capturedSinceAdvance = true;
            } else {
                i++;
            }
        }
    }

    /** The ball comes out and stays where it came out, since nothing here can be thrown. */
    @Override
    public boolean feed(String motorName) {
        if (chassis == null || held.isEmpty()) {
            return false;
        }
        LauncherConfig launcher = robot.launchers().get(motorName);
        if (launcher == null) {
            throw new IllegalArgumentException("no launcher is driven by a motor named \""
                    + motorName + "\"; the ones this robot declares are "
                    + robot.launchers().keySet());
        }
        int id = held.keySet().iterator().next();
        GameElement ball = held.get(id);
        Vec3 at = RobotFrame.feedPoint(chassis.pose(), launcher.mouth(),
                ball.radiusMetres());
        for (GameElement other : arrangement) {
            if (other.centre().minus(at).length() < other.radiusMetres() + ball.radiusMetres()) {
                return false;
            }
        }
        held.remove(id);
        ids.add(id);
        arrangement.add(ball.movedTo(at));
        fedBeforeAdvance = true;
        return true;
    }

    @Override
    public Map<Integer, GameElement> held() {
        return Collections.unmodifiableMap(held);
    }

    /**
     * Always out of range.
     *
     * <p>A beam needs something to cast against, and the collision world is the thing that is
     * missing here. {@code NaN} is the honest answer and the one the SDK's own sensors give when
     * they see nothing, so an OpMode meets a reading it already has to handle rather than a
     * plausible distance to a wall that was never measured.</p>
     */
    @Override
    public double rangeAlong(SensorConfig sensor) {
        return Double.NaN;
    }

    /** Nothing to run: there is no surface here, only a list of places balls are. */
    @Override
    public void setSweepPower(String servoName, double power) {
    }

    /**
     * Nothing to throw. A ball here cannot be moved by anything, and a launcher that quietly did
     * nothing is the honest answer for a build with no solver behind it.
     */
    @Override
    public void setLauncherSpeed(String motorName, double surfaceMetresPerSecond) {
    }

    /** Nothing to release: there is no solver behind this, only the list handed in. */
    @Override
    public void destroy() {
    }
}

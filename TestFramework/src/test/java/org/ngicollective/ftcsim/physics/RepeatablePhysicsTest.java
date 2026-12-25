package org.ngicollective.ftcsim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.ngicollective.ftcsim.camera.GameElement;
import org.ngicollective.ftcsim.camera.Structure;
import org.ngicollective.ftcsim.camera.TestBalls;
import org.ngicollective.ftcsim.camera.Vec3;
import org.ngicollective.ftcsim.sim.FieldConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The same field, stepped the same way, does the same thing whatever other worlds are doing. */
class RepeatablePhysicsTest {

    @Test
    void aWorldDoesNotDependOnTheWorldsBuiltBeforeIt() {
        assertEquals(collapsedPile(null), collapsedPile(null));
    }

    @Test
    void aWorldDoesNotDependOnOneSteppedBesideIt() {
        String alone = collapsedPile(null);
        FieldPhysics neighbour = pile();
        try {
            assertEquals(alone, collapsedPile(neighbour));
        } finally {
            neighbour.destroy();
        }
    }

    /** A leaning stack of balls: where it ends up is something many contacts at once decide. */
    private static FieldPhysics pile() {
        List<GameElement> balls = new ArrayList<>();
        for (int layer = 0; layer < 4; layer++) {
            for (int ball = 0; ball < 3; ball++) {
                balls.add(TestBalls.pollen(ball * 0.072 + layer * 0.01, 0.0)
                        .movedTo(new Vec3(
                                ball * 0.072 + layer * 0.01, layer * 0.005,
                                0.036 + layer * 0.072)));
            }
        }
        return new OdeFieldPhysics(balls, Collections.<Structure>emptyList(),
                FieldConfig.standard(), null);
    }

    /** Where a pile ends up, with {@code neighbour} stepped alternately if there is one. */
    private static String collapsedPile(FieldPhysics neighbour) {
        FieldPhysics world = pile();
        try {
            StringBuilder path = new StringBuilder();
            for (int tick = 0; tick < 50; tick++) {
                world.advance(0.02);
                if (neighbour != null) {
                    neighbour.advance(0.02);
                }
            }
            for (BodyState ball : world.bodies()) {
                path.append(ball.x()).append(',').append(ball.y()).append(',')
                        .append(ball.z()).append('\n');
            }
            return path.toString();
        } finally {
            world.destroy();
        }
    }
}

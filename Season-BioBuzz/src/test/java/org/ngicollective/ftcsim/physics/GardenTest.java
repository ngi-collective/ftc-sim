package org.ngicollective.ftcsim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.ngicollective.ftcsim.camera.GameElement;
import org.ngicollective.ftcsim.camera.Vec3;
import org.ngicollective.ftcsim.season.BioBuzzFlowers;
import org.ngicollective.ftcsim.season.BioBuzzGardens;
import org.ngicollective.ftcsim.sim.FieldConfig;

import java.util.ArrayList;
import java.util.List;

/** The POLLEN a match stages in the GARDENs, once a solver has had them. */
class GardenTest {

    @Test
    void eachGardenIsInItsOwnAlliancesCorner() {
        // Manual Figure 10-2: red's is where the red and audience walls meet, blue's is opposite.
        for (GameElement pollen : BioBuzzGardens.pollenIn(BioBuzzGardens.RED)) {
            assertTrue(pollen.centre().x() < 0.0 && pollen.centre().y() < 0.0, pollen.toString());
        }
        for (GameElement pollen : BioBuzzGardens.pollenIn(BioBuzzGardens.BLUE)) {
            assertTrue(pollen.centre().x() > 0.0 && pollen.centre().y() > 0.0, pollen.toString());
        }
    }

    @Test
    void stagedPollenStayInTheirLineAlongTheWall() {
        // A ball started inside a wall, or inside its neighbour, is fired out on the first step.
        List<GameElement> staged = new ArrayList<>(BioBuzzGardens.pollenIn(BioBuzzGardens.RED));
        staged.addAll(BioBuzzGardens.pollenIn(BioBuzzGardens.BLUE));
        FieldPhysics world = FieldPhysics.of(staged, BioBuzzFlowers.all(),
                FieldConfig.standard(), null);
        try {
            for (int tick = 0; tick < 100; tick++) {
                world.advance(0.02);
            }

            assertEquals(8, world.bodies().size());
            for (BodyState ball : world.bodies()) {
                Vec3 start = staged.get(ball.id()).centre();
                assertEquals(start.x(), ball.x(), 0.005, ball + " rolled along the wall");
                assertEquals(start.y(), ball.y(), 0.005, ball + " rolled out of the GARDEN");
            }
            assertFalse(world.moving(), "a staged GARDEN should be at rest");
        } finally {
            world.destroy();
        }
    }
}

package org.ngicollective.ftcsim.season;

import org.ngicollective.ftcsim.camera.GameElement;
import org.ngicollective.ftcsim.sim.FieldConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The two BioBuzz GARDENs, as far as a match's setup is concerned: where their POLLEN start.
 *
 * <p>A GARDEN is a taped strip about 23 by 2&nbsp;in along a perimeter wall (manual &sect;9.3), so
 * there is nothing here to collide with. Red's runs along the audience wall from the red corner and
 * blue's along the scoring wall from the blue one, which is manual Figure 10-2.</p>
 *
 * <p>Staging only: a ball lying in a GARDEN scores nothing here yet, and the tape is not drawn.</p>
 */
public final class BioBuzzGardens {

    public static final String RED = "GARDEN RED";
    public static final String BLUE = "GARDEN BLUE";

    /** Manual &sect;10.3.1: four POLLEN in each GARDEN. */
    private static final int STAGED = 4;

    /** Air left between a staged ball and whatever is beside it, so nothing starts in contact. */
    private static final double CLEARANCE_METRES = 0.001;

    private BioBuzzGardens() {
    }

    /**
     * The four POLLEN a match stages in one GARDEN.
     *
     * <p>"Placed in a line starting in the corner closest to the ALLIANCE AREA and contacting the
     * audience or rear perimeter wall" (&sect;10.3.1), so the first is in the corner and the rest
     * run along the wall towards the middle.</p>
     */
    public static List<GameElement> pollenIn(String gardenName) {
        // The two are half a turn apart about field centre: red's corner is (-X, -Y).
        double side;
        if (RED.equals(gardenName)) {
            side = -1.0;
        } else if (BLUE.equals(gardenName)) {
            side = 1.0;
        } else {
            throw new IllegalArgumentException("no GARDEN named \"" + gardenName + "\"; there are "
                    + Arrays.asList(RED, BLUE));
        }

        double spacing = BioBuzzElements.POLLEN_DIAMETER_METRES + CLEARANCE_METRES;
        double fromCentre = FieldConfig.standard().sizeMetres() / 2.0
                - BioBuzzElements.POLLEN_DIAMETER_METRES / 2.0 - CLEARANCE_METRES;

        List<GameElement> line = new ArrayList<>(STAGED);
        for (int ball = 0; ball < STAGED; ball++) {
            line.add(BioBuzzElements.pollen(side * (fromCentre - ball * spacing),
                    side * fromCentre));
        }
        return line;
    }
}

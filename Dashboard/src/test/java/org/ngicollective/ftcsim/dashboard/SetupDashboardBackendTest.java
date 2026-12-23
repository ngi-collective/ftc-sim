package org.ngicollective.ftcsim.dashboard;

import org.junit.jupiter.api.Test;
import org.ngicollective.ftcsim.dashboard.protocol.SimStatus;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The robotless backend still keeps the clock preferences the real session inherits. */
class SetupDashboardBackendTest {

    @Test
    void publishesAPauseSoTheButtonCanBePressedAgainToResume() {
        SetupDashboardBackend backend = new SetupDashboardBackend("example");
        List<SimStatus> heard = new ArrayList<>();
        backend.subscribeSimStatus(heard::add);

        backend.setSimTime(1.0, true);
        backend.setSimTime(1.0, false);

        assertEquals(2, heard.size());
        assertTrue(heard.get(0).paused);
        assertFalse(heard.get(1).paused);
    }

    @Test
    void refusesANonFiniteMultiplierRatherThanCarryItIntoTheSession() {
        SetupDashboardBackend backend = new SetupDashboardBackend("example");

        assertThrows(IllegalArgumentException.class, () -> backend.setSimTime(Double.NaN, false));
        assertEquals(1.0, backend.simStatus().multiplier);
    }
}

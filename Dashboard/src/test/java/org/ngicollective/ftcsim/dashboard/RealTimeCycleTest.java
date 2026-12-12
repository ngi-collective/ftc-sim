package org.ngicollective.ftcsim.dashboard;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * How much simulated time a production control cycle hands out: the wall time that really passed,
 * so the robot's speed does not depend on how promptly the cycles fire.
 *
 * <p>Fed made-up {@code nanoTime} readings rather than run against the clock, for the reason
 * {@link LocalDashboardBackend.TickSource} gives: a test of arithmetic should assert the
 * arithmetic, not how fast this machine happened to be.</p>
 */
class RealTimeCycleTest {

    private static final double TICK = LocalDashboardBackend.TICK_MILLIS / 1000.0;

    private static long millis(long millis) {
        return TimeUnit.MILLISECONDS.toNanos(millis);
    }

    @Test
    void theFirstCycleStandsForOnePeriod() {
        LocalDashboardBackend.RealTime time = new LocalDashboardBackend.RealTime();
        assertEquals(TICK, time.measure(millis(5_000)), 1e-12);
    }

    @Test
    void cyclesOnTimeHandOutOnePeriodEach() {
        LocalDashboardBackend.RealTime time = new LocalDashboardBackend.RealTime();
        time.measure(millis(1_000));
        for (int cycle = 1; cycle <= 10; cycle++) {
            assertEquals(TICK, time.measure(millis(1_000 + cycle * LocalDashboardBackend.TICK_MILLIS)),
                    1e-12);
        }
    }

    /**
     * The bug: cycles firing every 32 ms instead of every 20 handed out 20 ms each, so the robot
     * covered 62% of the ground it should have. Simulated time has to keep up with the wall clock
     * whatever the cadence.
     */
    @Test
    void lateCyclesStillAddUpToTheWallClock() {
        LocalDashboardBackend.RealTime time = new LocalDashboardBackend.RealTime();
        long now = millis(1_000);
        time.measure(now);
        double simulated = 0.0;
        long[] gaps = {32, 44, 20, 59, 13, 30, 32, 28, 40, 21};
        long wall = 0;
        for (long gap : gaps) {
            now += millis(gap);
            wall += gap;
            simulated += time.measure(now);
        }
        assertEquals(wall / 1000.0, simulated, 1e-9);
    }

    /** The executor's back-to-back replays of missed periods are not cycles of their own. */
    @Test
    void replaysOfMissedPeriodsAreSkipped() {
        LocalDashboardBackend.RealTime time = new LocalDashboardBackend.RealTime();
        assertEquals(false, time.isCatchUp(millis(1_000)), "nothing has run yet");
        time.measure(millis(1_000));
        assertEquals(true, time.isCatchUp(millis(1_001)));
        assertEquals(false, time.isCatchUp(millis(1_000 + LocalDashboardBackend.TICK_MILLIS)));
    }

    /** A stall is not lateness; releasing all of it at once would teleport the robot. */
    @Test
    void aStallIsBoundedToAFewCycles() {
        LocalDashboardBackend.RealTime time = new LocalDashboardBackend.RealTime();
        time.measure(millis(1_000));
        assertEquals(LocalDashboardBackend.MAX_CYCLE_MILLIS / 1000.0,
                time.measure(millis(1_000 + 3_000)), 1e-12);
        assertEquals(TICK, time.measure(millis(1_000 + 3_000 + LocalDashboardBackend.TICK_MILLIS)),
                1e-12);
    }
}

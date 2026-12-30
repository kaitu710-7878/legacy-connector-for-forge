package dev.modding.legacyconnector.core.perf;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class WindowPulseTest {
    @Test
    void earlyWindowOnlyTicksDuringStartupRegistrationWhenEarlyPackInactive() {
        assertTrue(WindowPulse.canTickEarlyWindow(false, true));
        assertFalse(WindowPulse.canTickEarlyWindow(true, true));
        assertFalse(WindowPulse.canTickEarlyWindow(false, false));
        assertFalse(WindowPulse.canTickEarlyWindow(true, false));
    }
}

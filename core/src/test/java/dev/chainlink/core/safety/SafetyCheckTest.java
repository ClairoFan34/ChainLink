package dev.chainlink.core.safety;

import dev.chainlink.core.safety.SafetyCheck.State;
import dev.chainlink.core.safety.SafetyCheck.Warning;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SafetyCheckTest {
    @Test
    void safeSetupHasNoWarnings() {
        List<Warning> w = SafetyCheck.evaluate(new State(true, false, true));
        assertTrue(w.isEmpty());
        assertTrue(SafetyCheck.sharingAllowed(w));
    }

    @Test
    void whitelistOffBlocksSharing() {
        List<Warning> w = SafetyCheck.evaluate(new State(false, false, true));
        assertEquals(List.of(Warning.WHITELIST_OFF), w);
        assertFalse(SafetyCheck.sharingAllowed(w));
    }

    @Test
    void accountChecksOffBlocksSharing() {
        List<Warning> w = SafetyCheck.evaluate(new State(true, false, false));
        assertEquals(List.of(Warning.ACCOUNT_CHECKS_OFF), w);
        assertFalse(SafetyCheck.sharingAllowed(w));
    }

    @Test
    void commandsForEveryoneWarnsButDoesNotBlock() {
        List<Warning> w = SafetyCheck.evaluate(new State(true, true, true));
        assertEquals(List.of(Warning.COMMANDS_FOR_EVERYONE), w);
        assertTrue(SafetyCheck.sharingAllowed(w));
    }

    @Test
    void allWarningsInStableOrder() {
        assertEquals(List.of(Warning.WHITELIST_OFF, Warning.COMMANDS_FOR_EVERYONE, Warning.ACCOUNT_CHECKS_OFF),
                SafetyCheck.evaluate(new State(false, true, false)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Notch", "abc", "a_b_c_1234567890", "  Steve  "})
    void acceptsValidNames(String raw) {
        assertEquals(raw.strip(), SafetyCheck.normaliseMinecraftName(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ab", "seventeen_chars_x", "has space", "émile", "a-b", "@everyone"})
    void rejectsInvalidNames(String raw) {
        assertNull(SafetyCheck.normaliseMinecraftName(raw));
    }

    @Test
    void nullNameIsRejected() {
        assertNull(SafetyCheck.normaliseMinecraftName(null));
    }
}

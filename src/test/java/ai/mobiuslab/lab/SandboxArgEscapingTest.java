package ai.mobiuslab.lab;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A JSON argument handed to an agent-written script must survive Windows command-line re-parsing:
 * unescaped, CommandLineToArgvW drops the quotes and the script fails with a JSON decode error.
 */
class SandboxArgEscapingTest {

    @Test
    void jsonQuotesAreEscaped() {
        assertEquals("{\\\"sequence\\\":\\\"ACGT\\\"}",
                DockerSandbox.escapeWindowsArg("{\"sequence\":\"ACGT\"}"));
    }

    @Test
    void backslashesBeforeAQuoteAreDoubled() {
        // JSON "a\\" -> the two backslashes guard the closing quote, so both must be doubled
        assertEquals("{\\\"a\\\":\\\"x\\\\\\\\\\\"}", DockerSandbox.escapeWindowsArg("{\"a\":\"x\\\\\"}"));
    }

    @Test
    void textWithoutQuotesIsUnchanged() {
        assertEquals("classify", DockerSandbox.escapeWindowsArg("classify"));
        assertEquals("a\\b", DockerSandbox.escapeWindowsArg("a\\b"));
    }
}

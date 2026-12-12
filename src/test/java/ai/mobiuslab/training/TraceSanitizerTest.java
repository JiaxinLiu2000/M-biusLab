package ai.mobiuslab.training;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Secret redaction and sealed detection of exported traces. */
class TraceSanitizerTest {

    private final TraceSanitizer s = TraceSanitizer.defaults();

    @Test
    void redactsSafetySecretPatterns() {
        String out = s.redact("key sk-abcdefghijklmnopqrstuv and ghp_abcdefghijklmnopqrstuvwx and ANTHROPIC_API_KEY");
        assertThat(out).doesNotContain("sk-abc").doesNotContain("ghp_abc").doesNotContain("ANTHROPIC_API_KEY")
                .contains(TraceSanitizer.REDACTED).startsWith("key ");
    }

    @Test
    void redactsWholePrivateKeyBlock() {
        String out = s.redact("a -----BEGIN RSA PRIVATE KEY-----\\nMIIEsecretbody\\n-----END RSA PRIVATE KEY----- b");
        assertThat(out).isEqualTo("a " + TraceSanitizer.REDACTED + " b");
    }

    @Test
    void detectsSealedRuns() {
        assertThat(TraceSanitizer.sealed("{\"sealed\":true}")).isTrue();
        assertThat(TraceSanitizer.sealed("{\"__sealed\":true,\"q\":1}")).isTrue();
        assertThat(TraceSanitizer.sealed("{\"q\":\"x\"}")).isFalse();
        assertThat(TraceSanitizer.sealed(null)).isFalse();
    }
}

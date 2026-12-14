package ai.mobiuslab.llm;

import ai.mobiuslab.common.MobiusProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The output language is enforced on every call, after the caller's own system prompt. */
class ClaudeCliPromptTest {

    @TempDir
    Path tmp;

    private ClaudeCliClient client(String language) {
        return new ClaudeCliClient(new MobiusProperties.Claude("claude", Duration.ofSeconds(5),
                Duration.ofSeconds(5), 4, language), tmp, LlmProperties.defaults());
    }

    @Test
    void everyCallEndsWithTheOutputLanguageRule() throws Exception {
        ClaudeCliClient.Prompt p = client(null).render(
                List.of(ChatMessage.system("You are a referee."), ChatMessage.user("用中文回答")), 0, tmp);

        assertTrue(p.system().startsWith("You are a referee."), p.system());
        assertTrue(p.system().contains("Output language: English"), p.system());
        assertTrue(p.system().indexOf("Output language") > p.system().indexOf("referee"),
                "the rule must come last so it outranks the caller's prompt");
        assertEquals("用中文回答", p.user().trim());
    }

    @Test
    void anotherLanguageCanBeConfigured() throws Exception {
        assertTrue(client("français").render(List.of(ChatMessage.user("hi")), 0, tmp)
                .system().contains("Output language: français"));
    }
}

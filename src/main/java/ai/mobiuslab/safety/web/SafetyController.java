package ai.mobiuslab.safety.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.safety.SafetyChatService;
import ai.mobiuslab.safety.SafetyPolicyService;
import ai.mobiuslab.safety.SafetySettings;
import ai.mobiuslab.safety.VerdictStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** User-facing safety API: policy, settings, safety-officer chat and verdict history. */
@RestController
@RequestMapping("/api/safety")
public class SafetyController {

    private final SafetyPolicyService policy;
    private final SafetyChatService chat;
    private final VerdictStore verdicts;

    public SafetyController(SafetyPolicyService policy, SafetyChatService chat, VerdictStore verdicts) {
        this.policy = policy;
        this.chat = chat;
        this.verdicts = verdicts;
    }

    /** Policy update body. */
    public record PolicyUpdate(String content, String reason) {
    }

    /** Chat request body. */
    public record ChatBody(String message) {
    }

    /** A verdict page with the cursor for the next (older) page, null when exhausted. */
    public record VerdictPage(List<VerdictStore.StoredVerdict> items, Long nextCursor) {
    }

    /** Current policy document. */
    @GetMapping("/policy")
    public SafetyPolicyService.PolicyDocument getPolicy() {
        return policy.policy();
    }

    /** Replaces the policy document (user only). */
    @PutMapping("/policy")
    public SafetyPolicyService.PolicyDocument putPolicy(@RequestBody PolicyUpdate body) {
        return policy.update(body.content(), Actor.USER, body.reason() == null ? "user edit" : body.reason());
    }

    /** Current settings. */
    @GetMapping("/settings")
    public SafetySettings getSettings() {
        return policy.settings();
    }

    /** Patches settings (null fields keep their value). */
    @PutMapping("/settings")
    public SafetySettings putSettings(@RequestBody SafetySettings patch) {
        return policy.updateSettings(patch, Actor.USER);
    }

    /** Sends a message to the safety officer. */
    @PostMapping("/chat")
    public SafetyChatService.Message chat(@RequestBody ChatBody body) {
        return chat.send(body.message());
    }

    /** Chat history, oldest first. */
    @GetMapping("/chat")
    public List<SafetyChatService.Message> history(@RequestParam(defaultValue = "50") int limit) {
        return chat.recent(Math.min(Math.max(limit, 1), 200));
    }

    /** Confirms and applies a policy proposal made in the chat. */
    @PostMapping("/chat/{id}/apply-proposal")
    public SafetyPolicyService.PolicyDocument apply(@PathVariable String id) {
        return chat.applyProposal(id, Actor.USER);
    }

    /** Verdicts newest first, keyset-paginated by id. */
    @GetMapping("/verdicts")
    public VerdictPage verdicts(@RequestParam(required = false) Long cursor, @RequestParam(defaultValue = "50") int limit) {
        int l = Math.min(Math.max(limit, 1), 200);
        List<VerdictStore.StoredVerdict> items = verdicts.page(cursor, l);
        return new VerdictPage(items, items.size() < l ? null : items.get(items.size() - 1).id());
    }
}

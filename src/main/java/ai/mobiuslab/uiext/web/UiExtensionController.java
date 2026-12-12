package ai.mobiuslab.uiext.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.uiext.DefaultUiExtensionService;
import ai.mobiuslab.uiext.UiProposal;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

/** REST API for agent-proposed UI extensions: propose, inspect, screenshot, resolve, list applied, roll back. */
@RestController
@RequestMapping("/api/ui-extensions")
public class UiExtensionController {

    private final DefaultUiExtensionService service;

    /** Creates the controller. */
    public UiExtensionController(DefaultUiExtensionService service) {
        this.service = service;
    }

    /** Propose request; {@code files} maps paths relative to the extension folder to content. */
    public record ProposeRequest(String projectId, String extensionId, String title, String description,
                                 Map<String, String> files, String requestedBy) {
    }

    /** Rollback request. */
    public record RollbackRequest(String reason, String requestedBy) {
    }

    /** Resolve request; {@code answer} optionally answers the open decision first. */
    public record ResolveRequest(String answer) {
    }

    /** Validates, previews, reviews and (when allowed) applies an extension change. */
    @PostMapping
    public UiProposal propose(@RequestBody ProposeRequest r) {
        return service.propose(actor(r.requestedBy()), r.projectId(), r.extensionId(), r.title(), r.description(),
                r.files());
    }

    /** Applied extensions (latest version each). */
    @GetMapping("/applied")
    public List<UiProposal> applied() {
        return service.applied();
    }

    /** A proposal by id. */
    @GetMapping("/{proposalId}")
    public UiProposal get(@PathVariable String proposalId) {
        return service.get(proposalId);
    }

    /** Restores the previous applied version of an extension (or removes it). */
    @PostMapping("/{extensionId}/rollback")
    public UiProposal rollback(@PathVariable String extensionId, @RequestBody(required = false) RollbackRequest r) {
        return service.rollback(extensionId, actor(r == null ? null : r.requestedBy()), r == null ? null : r.reason());
    }

    /** Applies the user's answer to an escalated or screenshot-failed proposal. */
    @PostMapping("/proposals/{id}/resolve")
    public UiProposal resolve(@PathVariable String id, @RequestBody(required = false) ResolveRequest r) {
        return service.answerAndResolve(id, r == null ? null : r.answer(), Actor.USER);
    }

    /** The PNG screenshot reviewed by the safety officer. */
    @GetMapping(value = "/proposals/{id}/screenshot", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> screenshot(@PathVariable String id) {
        var path = service.screenshot(id).orElseThrow(() -> MobiusException.notFound("screenshot", id));
        try {
            return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(Files.readAllBytes(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Actor actor(String s) {
        return s == null || s.isBlank() ? Actor.USER : Actor.parse(s);
    }
}

package ai.mobiuslab.uiext.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.uiext.UiDocument;
import ai.mobiuslab.uiext.UiThemeService;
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

/** REST API for the agent-modifiable theme and layout: current, proposals, history, resolve, rollback. */
@RestController
@RequestMapping("/api/ui")
public class UiThemeController {

    private final UiThemeService service;

    /** Creates the controller. */
    public UiThemeController(UiThemeService service) {
        this.service = service;
    }

    /** Proposal request: {@code patch} is a theme or layout patch; {@code requestedBy} an actor string (default user). */
    public record ProposalRequest(String projectId, Map<String, Object> patch, String reason, String requestedBy) {
    }

    /** Rollback request. */
    public record RollbackRequest(String reason, String requestedBy) {
    }

    /** Resolve request answering the open decision. */
    public record ResolveRequest(String answer) {
    }

    /** The applied theme (or defaults, version 0). */
    @GetMapping("/theme")
    public UiDocument theme() {
        return service.theme();
    }

    /** The applied layout (or defaults, version 0). */
    @GetMapping("/layout")
    public UiDocument layout() {
        return service.layout();
    }

    /** The built-in default theme (version 0); the frontend diffs against it to find real overrides. */
    @GetMapping("/theme/defaults")
    public UiDocument themeDefaults() {
        return UiThemeService.defaults(UiDocument.THEME);
    }

    /** Proposes a theme patch. */
    @PostMapping("/theme/proposals")
    public UiDocument proposeTheme(@RequestBody ProposalRequest r) {
        return service.propose(actor(r.requestedBy()), UiDocument.THEME, r.projectId(), r.patch(), r.reason());
    }

    /** Proposes a layout patch. */
    @PostMapping("/layout/proposals")
    public UiDocument proposeLayout(@RequestBody ProposalRequest r) {
        return service.propose(actor(r.requestedBy()), UiDocument.LAYOUT, r.projectId(), r.patch(), r.reason());
    }

    /** One proposal (also used by the frontend preview route). */
    @GetMapping({"/theme/proposals/{id}", "/layout/proposals/{id}", "/proposals/{id}"})
    public UiDocument proposal(@PathVariable String id) {
        return service.get(id);
    }

    /** All versions of {@code theme} or {@code layout}, newest first. */
    @GetMapping("/{kind}/history")
    public List<UiDocument> history(@PathVariable String kind) {
        return service.history(kind);
    }

    /** Restores the previous applied version (or the defaults). */
    @PostMapping("/{kind}/rollback")
    public UiDocument rollback(@PathVariable String kind, @RequestBody(required = false) RollbackRequest r) {
        return service.rollback(kind, actor(r == null ? null : r.requestedBy()), r == null ? null : r.reason());
    }

    /** Applies the user's answer to an escalated proposal. */
    @PostMapping("/proposals/{id}/resolve")
    public UiDocument resolve(@PathVariable String id, @RequestBody(required = false) ResolveRequest r) {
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

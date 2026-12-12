package ai.mobiuslab.visual.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.visual.IconAsset;
import ai.mobiuslab.visual.IconGenerator;
import ai.mobiuslab.visual.IconService;
import ai.mobiuslab.visual.StyleGuideService;
import ai.mobiuslab.visual.StyleGuideVersion;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ai.mobiuslab.visual.IconBinding;
import java.util.List;

/** REST API for canvas icons: presets, icon JSON/SVG, agent drawing, entity bindings and the style guide. */
@RestController
@RequestMapping("/api/visual")
public class VisualController {

    /** CSP sent with raw SVG so a directly opened icon can never run script or load resources. */
    static final String SVG_CSP = "default-src 'none'; style-src 'unsafe-inline'";

    private static final MediaType SVG = MediaType.parseMediaType("image/svg+xml");

    private final IconService icons;
    private final IconGenerator generator;
    private final StyleGuideService guide;

    /** Creates the controller. */
    public VisualController(IconService icons, IconGenerator generator, StyleGuideService guide) {
        this.icons = icons;
        this.generator = generator;
        this.guide = guide;
    }

    /** Generate request. */
    public record GenerateRequest(String kindHint, String description, String requestedBy) {
    }

    /** Binding request. */
    public record BindRequest(String iconId) {
    }

    /** Latest version of every preset icon. */
    @GetMapping("/presets")
    public List<IconAsset> presets() {
        return icons.presets();
    }

    /** Raw sanitized SVG of an icon (latest or {@code version}). */
    @GetMapping("/icons/{id}.svg")
    public ResponseEntity<String> svg(@PathVariable String id, @RequestParam(required = false) Integer version) {
        IconAsset icon = icons.get(id, version);
        return ResponseEntity.ok().contentType(SVG)
                .header("Content-Security-Policy", SVG_CSP)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, version == null ? "no-cache" : "max-age=86400, immutable")
                .body(icon.svg());
    }

    /** Icon as JSON (latest or {@code version}). */
    @GetMapping("/icons/{id}")
    public IconAsset icon(@PathVariable String id, @RequestParam(required = false) Integer version) {
        return icons.get(id, version);
    }

    /** Asks the drawing agent for a new icon version for a kind hint. */
    @PostMapping("/icons/generate")
    public IconAsset generate(@RequestBody GenerateRequest body) {
        if (body == null) {
            throw MobiusException.invalid("body is required");
        }
        String by = body.requestedBy() == null || body.requestedBy().isBlank() ? "user" : body.requestedBy();
        return generator.generate(by, body.kindHint(), body.description());
    }

    /** Binding request with the entity in the body (node ids contain a slash: {@code agentId/geneId}). */
    public record EntityBindRequest(String entityType, String entityId, String iconId) {
    }

    /** Bindings of an entity type ({@code module}, {@code node}, {@code agent}, ...; all when omitted) for the canvas. */
    @GetMapping("/bindings")
    public List<IconBinding> bindings(@RequestParam(required = false) String entityType) {
        return icons.bindings(entityType);
    }

    /** Binds an icon to any entity, including nodes ({@code entityId = agentId/geneId}); idempotent. */
    @PostMapping("/bindings")
    public IconAsset bindEntity(@RequestBody EntityBindRequest body) {
        if (body == null || body.iconId() == null) {
            throw MobiusException.invalid("iconId is required");
        }
        return icons.bind(body.entityType(), body.entityId(), body.iconId(), Actor.USER);
    }

    /** Binds an icon to a canvas entity (idempotent). */
    @PutMapping("/bindings/{entityType}/{entityId}")
    public IconAsset bind(@PathVariable String entityType, @PathVariable String entityId,
                          @RequestBody BindRequest body) {
        if (body == null || body.iconId() == null) {
            throw MobiusException.invalid("iconId is required");
        }
        return icons.bind(entityType, entityId, body.iconId(), Actor.USER);
    }

    /** Current icon style guide. */
    @GetMapping("/style-guide")
    public StyleGuideVersion styleGuide() {
        return guide.current();
    }
}

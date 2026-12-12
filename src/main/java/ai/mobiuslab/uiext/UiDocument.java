package ai.mobiuslab.uiext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * One version of a UI theme or layout document. Theme content: {@code {"paper":{token:value}, "ink":{...}}};
 * layout content: {@code {panelOrder, panels, dockWidth, canvasLayers}}. Version 0 (id null) is the built-in default.
 *
 * @param id            proposal id (null for the built-in default)
 * @param kind          {@code theme} or {@code layout}
 * @param version       per-kind version
 * @param projectId     project the request came from (nullable)
 * @param content       full merged document
 * @param status        PENDING, NEEDS_USER, DENIED, APPLIED, SUPERSEDED or ROLLED_BACK
 * @param reason        why the change was requested
 * @param reasons       hard-rule, safety or user reasons
 * @param screenshotPath reviewed preview screenshot (nullable)
 * @param requestedBy   actor string of the requester
 * @param createdAt     creation time
 */
public record UiDocument(String id, String kind, int version, String projectId, Map<String, Object> content,
                         String status, String reason, List<String> reasons, String screenshotPath, String requestedBy,
                         Instant createdAt) {

    /** Theme document kind. */
    public static final String THEME = "theme";
    /** Layout document kind. */
    public static final String LAYOUT = "layout";

    /** Copy with a new status, screenshot and reasons. */
    public UiDocument with(String newStatus, String shot, List<String> newReasons) {
        return new UiDocument(id, kind, version, projectId, content, newStatus, reason, newReasons, shot, requestedBy,
                createdAt);
    }
}

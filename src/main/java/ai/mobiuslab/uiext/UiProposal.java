package ai.mobiuslab.uiext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A proposed change to an agent-modifiable frontend extension.
 *
 * @param id           proposal id
 * @param projectId    project the change was made for (null = platform-wide)
 * @param extensionId  extension folder name under frontend/src/extensions
 * @param version      extension version this proposal would create
 * @param title        short title
 * @param description  what the user will see
 * @param files        relative path inside the extension folder -> file content
 * @param status       PENDING, SCREENSHOT_FAILED, DENIED, NEEDS_USER, APPLIED, ROLLED_BACK
 * @param screenshotPath absolute path of the preview screenshot reviewed by the safety officer
 * @param reasons      review reasons
 * @param requestedBy  actor string
 * @param createdAt    creation time
 */
public record UiProposal(String id, String projectId, String extensionId, int version, String title,
                         String description, Map<String, String> files, String status, String screenshotPath,
                         List<String> reasons, String requestedBy, Instant createdAt) {
}

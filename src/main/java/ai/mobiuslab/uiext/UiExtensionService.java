package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Map;

/**
 * Lets agents (and the user through the master) change the UI safely: files may only be written inside
 * frontend/src/extensions/<extensionId>/; core UI (safety, chat, settings) is protected by hard rules;
 * every change is previewed, screenshotted and reviewed (FRONTEND_CHANGE) before it is applied, and
 * every applied version can be rolled back. Usable in every project phase, including preparation.
 */
public interface UiExtensionService {

    /** Validates, previews, screenshots, reviews and (when allowed) applies a change. */
    UiProposal propose(Actor actor, String projectId, String extensionId, String title, String description,
                       Map<String, String> files);

    /** A proposal by id. */
    UiProposal get(String proposalId);

    /** Applied extensions (latest version each). */
    List<UiProposal> applied();

    /** Restores the previous applied version of an extension (or removes it when none). */
    UiProposal rollback(String extensionId, Actor actor, String reason);
}

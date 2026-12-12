package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Optional;

/** Persistence for versioned theme and layout documents. */
public interface UiThemeStore {

    /** Inserts a draft, allocating the next version of its kind; returns the stored document. */
    UiDocument insert(UiDocument draft, Actor actor);

    /** A document by id. */
    Optional<UiDocument> find(String id);

    /** Updates status, screenshot and reasons. */
    UiDocument update(String id, String status, String screenshotPath, List<String> reasons, Actor actor);

    /** Links the user decision resolving a document. */
    void setDecision(String id, String decisionId, Actor actor);

    /** Linked decision id, if any. */
    Optional<String> decisionId(String id);

    /** The APPLIED document of a kind, if any. */
    Optional<UiDocument> current(String kind);

    /** All versions of a kind, newest first. */
    List<UiDocument> history(String kind);
}

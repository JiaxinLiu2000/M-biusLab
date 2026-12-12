package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Optional;

/** Persistence for UI proposals and applied extension versions. */
public interface UiProposalStore {

    /** Applied-version states. */
    String APPLIED = "APPLIED";
    /** A version replaced by a newer applied one (still restorable by rollback). */
    String SUPERSEDED = "SUPERSEDED";
    /** A version removed by rollback. */
    String ROLLED_BACK = "ROLLED_BACK";

    /** Inserts a new proposal, allocating the next version of its extension; returns the stored proposal. */
    UiProposal insert(UiProposal draft, Actor actor);

    /** A proposal by id. */
    Optional<UiProposal> find(String proposalId);

    /** Updates status, screenshot path and reasons of a proposal. */
    UiProposal update(String proposalId, String status, String screenshotPath, List<String> reasons, Actor actor);

    /** Links the user decision that resolves a proposal. */
    void setDecision(String proposalId, String decisionId, Actor actor);

    /** The linked decision id, if any. */
    Optional<String> decisionId(String proposalId);

    /** Records an applied version (archived at {@code archivePath}); the previously applied one becomes SUPERSEDED. */
    void addVersion(String extensionId, int version, String proposalId, String archivePath, Actor actor);

    /** Sets the status of one applied version row. */
    void setVersionStatus(String extensionId, int version, String status, Actor actor);

    /** The currently applied version of an extension. */
    Optional<AppliedVersion> current(String extensionId);

    /** The newest SUPERSEDED version older than {@code before}. */
    Optional<AppliedVersion> previous(String extensionId, int before);

    /** Current applied version of every extension. */
    List<AppliedVersion> allCurrent();

    /** One row of ui_extension_version. */
    record AppliedVersion(String extensionId, int version, String proposalId, String archivePath, String status) {
    }
}

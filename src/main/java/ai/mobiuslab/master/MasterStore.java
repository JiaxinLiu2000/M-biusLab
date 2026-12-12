package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import java.util.List;

/** Persistence port of the master module (projects, conversation, uploads, designs, council). */
public interface MasterStore {

    /** Inserts a new project. */
    Project insertProject(Project project, Actor actor);

    /** Project by id, or null. */
    Project project(String projectId);

    /** All live projects, newest first. */
    List<Project> projects();

    /** Updates mutable project fields and records a revision. */
    Project updateProject(Project project, Actor actor, String reason);

    /** Atomically moves a project from one phase to another; false when it is not in {@code from}. */
    boolean claimPhase(String projectId, ProjectPhase from, ProjectPhase to, Actor actor);

    /** Appends a conversation message; the researcher is inherited from {@code replyTo} when not given. */
    default ProjectMessage addMessage(String projectId, MessageRole role, String content, String triage, boolean forwarded,
                                      String replyTo) {
        return addMessage(projectId, role, content, triage, forwarded, replyTo, null);
    }

    /** Appends a conversation message owned by a researcher (null: inherit from {@code replyTo}). */
    ProjectMessage addMessage(String projectId, MessageRole role, String content, String triage, boolean forwarded,
                              String replyTo, String researcherId);

    /** Message by id, or null. */
    ProjectMessage message(String messageId);

    /** Messages with seq greater than {@code afterSeq}, oldest first. */
    default List<ProjectMessage> messages(String projectId, long afterSeq, int limit) {
        return messages(projectId, afterSeq, limit, null);
    }

    /** Messages after {@code afterSeq}, oldest first, restricted to one researcher's thread when {@code researcherId} is set. */
    List<ProjectMessage> messages(String projectId, long afterSeq, int limit, String researcherId);

    /** The newest {@code limit} messages, oldest first. */
    List<ProjectMessage> recentMessages(String projectId, int limit);

    /** Marks a message forwarded to the master inbox with its triage label. */
    void markForwarded(String messageId, String triage);

    /** True when a MASTER reply to the message exists. */
    boolean hasMasterReply(String messageId);

    /** Forwarded user messages without a MASTER reply yet, oldest first. */
    List<ProjectMessage> pendingForwarded();

    /** Upload with the given content hash, or null. */
    ProjectUpload findUpload(String projectId, String sha256);

    /** Records an upload. */
    ProjectUpload addUpload(ProjectUpload upload, Actor actor);

    /** Uploads of a project, newest first. */
    List<ProjectUpload> uploads(String projectId);

    /** Adds the next design version as DRAFT and supersedes older drafts. */
    DesignVersion addDesign(String projectId, DesignDoc body, Actor actor);

    /** Latest design version, or null. */
    DesignVersion latestDesign(String projectId);

    /** The APPROVED design version, or null. */
    DesignVersion approvedDesign(String projectId);

    /** A specific design version, or null. */
    DesignVersion design(String projectId, int version);

    /** Approves one version and supersedes every other version of the project. */
    DesignVersion approveDesign(String projectId, int version, Actor actor);

    /** Replaces a design version's body in place (used for held-out redaction) and records a revision. */
    DesignVersion replaceDesignBody(String designId, DesignDoc body, Actor actor, String reason);

    /** Persists a council decision with its votes. */
    void saveDecision(CouncilDecision decision, Actor actor);

    /** Council decisions of a project, newest first. */
    List<CouncilDecision> decisions(String projectId);
}

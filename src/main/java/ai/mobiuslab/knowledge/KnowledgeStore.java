package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Optional;

/** Persistence for seed bookkeeping, skill versions and the append-only skill usage journal. */
public interface KnowledgeStore {

    /** Bookkeeping row of one seed file: stable seed id, content hash and the current backing note. */
    record SeedRow(String seedId, String path, String contentHash, String noteId) {
    }

    /** Usage counters of one skill. */
    record Usage(long uses, long successes) {
    }

    /** Seed row by seed id. */
    Optional<SeedRow> seed(String seedId);

    /** All seed rows. */
    List<SeedRow> seeds();

    /** Inserts or updates the seed row (audited). */
    void upsertSeed(SeedRow row, Actor actor);

    /** Latest ACTIVE version of a skill. */
    Optional<Skill> latest(String skillId);

    /** Skill version backed by a memory note. */
    Optional<Skill> byNote(String noteId);

    /** Latest ACTIVE versions of all skills. */
    List<Skill> allLatest();

    /** Inserts a new ACTIVE version; false when (skillId, version) already exists. */
    boolean insert(Skill skill, Actor actor);

    /** Marks one version SUPERSEDED (audited). */
    void supersede(String skillId, int version, Actor actor);

    /** Appends one usage record. */
    void recordUsage(String skillId, int version, String agentId, boolean success);

    /** Usage counters over all versions of a skill. */
    Usage usage(String skillId);
}

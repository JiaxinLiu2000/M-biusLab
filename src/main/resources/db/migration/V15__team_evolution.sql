-- Team evolution: per-run team/entry binding and topology-level candidates (runs and decisions reuse S11 tables).

CREATE TABLE IF NOT EXISTS team_evolution_run (
    run_id         VARCHAR(40)  NOT NULL PRIMARY KEY,
    team_id        VARCHAR(80)  NOT NULL,
    entry_agent_id VARCHAR(80)  NOT NULL,
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by     VARCHAR(80)  NOT NULL,
    updated_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by     VARCHAR(80)  NOT NULL,
    row_version    INT          NOT NULL DEFAULT 0,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at     DATETIME(3)  NULL,
    deleted_by     VARCHAR(80)  NULL,
    INDEX idx_team_evo_run_team (team_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS team_evolution_candidate (
    id                    VARCHAR(40)  NOT NULL PRIMARY KEY,
    run_id                VARCHAR(40)  NOT NULL,
    generation            INT          NOT NULL,
    parent_topology_id    VARCHAR(40)  NOT NULL,
    candidate_topology_id VARCHAR(40)  NULL,
    master_genome_id      VARCHAR(40)  NULL,
    edits                 MEDIUMTEXT   NOT NULL,
    edit_budget           INT          NOT NULL,
    edits_hash            CHAR(64)     NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    created_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by            VARCHAR(80)  NOT NULL,
    updated_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by            VARCHAR(80)  NOT NULL,
    row_version           INT          NOT NULL DEFAULT 0,
    deleted               TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at            DATETIME(3)  NULL,
    deleted_by            VARCHAR(80)  NULL,
    INDEX idx_team_evo_cand_run (run_id, generation)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

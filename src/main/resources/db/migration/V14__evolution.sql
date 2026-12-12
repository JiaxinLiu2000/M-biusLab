-- S11 Evolution: objectives, runs, candidates, decision evidence chain and per-objective fitness.

CREATE TABLE IF NOT EXISTS objective (
    id          VARCHAR(80)   NOT NULL PRIMARY KEY,
    goal_id     VARCHAR(80)   NOT NULL,
    name        VARCHAR(120)  NOT NULL,
    description TEXT          NULL,
    direction   VARCHAR(8)    NOT NULL,
    weight      DOUBLE        NOT NULL DEFAULT 1,
    created_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)   NOT NULL,
    updated_at  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)   NOT NULL,
    row_version INT           NOT NULL DEFAULT 0,
    deleted     TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)   NULL,
    deleted_by  VARCHAR(80)   NULL,
    UNIQUE KEY uk_objective_goal_name (goal_id, name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS evolution_run (
    id                 VARCHAR(40)  NOT NULL PRIMARY KEY,
    goal_id            VARCHAR(80)  NOT NULL,
    project_id         VARCHAR(80)  NULL,
    agent_id           VARCHAR(80)  NOT NULL,
    objective_id       VARCHAR(80)  NOT NULL,
    lineage_id         VARCHAR(255) NOT NULL,
    status             VARCHAR(16)  NOT NULL,
    generation         INT          NOT NULL DEFAULT 0,
    config             TEXT         NOT NULL,
    baseline_genome_id VARCHAR(40)  NULL,
    message            VARCHAR(1000) NULL,
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by         VARCHAR(80)  NOT NULL,
    updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by         VARCHAR(80)  NOT NULL,
    row_version        INT          NOT NULL DEFAULT 0,
    deleted            TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at         DATETIME(3)  NULL,
    deleted_by         VARCHAR(80)  NULL,
    INDEX idx_evo_run_key (goal_id, agent_id, objective_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS evolution_candidate (
    id                  VARCHAR(40)  NOT NULL PRIMARY KEY,
    run_id              VARCHAR(40)  NOT NULL,
    generation          INT          NOT NULL,
    parent_genome_id    VARCHAR(40)  NOT NULL,
    candidate_genome_id VARCHAR(40)  NULL,
    edits               MEDIUMTEXT   NOT NULL,
    edit_budget         INT          NOT NULL,
    edits_hash          CHAR(64)     NOT NULL,
    status              VARCHAR(20)  NOT NULL,
    created_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by          VARCHAR(80)  NOT NULL,
    updated_at          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by          VARCHAR(80)  NOT NULL,
    row_version         INT          NOT NULL DEFAULT 0,
    deleted             TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at          DATETIME(3)  NULL,
    deleted_by          VARCHAR(80)  NULL,
    INDEX idx_evo_cand_run (run_id, generation)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS evolution_decision (
    id                    VARCHAR(40)   NOT NULL PRIMARY KEY,
    candidate_id          VARCHAR(40)   NOT NULL,
    goal_id               VARCHAR(80)   NOT NULL,
    run_id                VARCHAR(40)   NOT NULL,
    parent_score          DOUBLE        NOT NULL,
    candidate_score       DOUBLE        NOT NULL,
    parent_by_category    TEXT          NULL,
    candidate_by_category TEXT          NULL,
    cost_ratio            DOUBLE        NULL,
    decision              VARCHAR(10)   NOT NULL,
    reason                VARCHAR(2000) NULL,
    criteria_version      VARCHAR(80)   NULL,
    advisory_id           VARCHAR(40)   NULL,
    created_at            DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_evo_dec_goal (goal_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS objective_fitness (
    genome_id    VARCHAR(40) NOT NULL,
    objective_id VARCHAR(80) NOT NULL,
    split        VARCHAR(12) NOT NULL,
    score        DOUBLE      NOT NULL,
    created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_fitness (genome_id, objective_id, split)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- Held-out accountability: per-lineage HELD_OUT check counter, checked genomes, last comparison and evolution lock.

CREATE TABLE IF NOT EXISTS held_out_ledger (
    lineage_id          VARCHAR(255)  NOT NULL PRIMARY KEY,
    goal_id             VARCHAR(80)   NOT NULL,
    agent_id            VARCHAR(80)   NOT NULL,
    checks              INT           NOT NULL DEFAULT 0,
    evaluations         INT           NOT NULL DEFAULT 0,
    extra_allowance     INT           NOT NULL DEFAULT 0,
    checked_genome_ids  TEXT          NOT NULL,
    keeps_at_last_check INT           NOT NULL DEFAULT 0,
    last_comparison     MEDIUMTEXT    NULL,
    locked              TINYINT(1)    NOT NULL DEFAULT 0,
    check_decision_id   VARCHAR(64)   NULL,
    unlock_decision_id  VARCHAR(64)   NULL,
    created_at          DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by          VARCHAR(80)   NOT NULL,
    updated_at          DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by          VARCHAR(80)   NOT NULL,
    row_version         INT           NOT NULL DEFAULT 0,
    deleted             TINYINT(1)    NOT NULL DEFAULT 0,
    deleted_at          DATETIME(3)   NULL,
    deleted_by          VARCHAR(80)   NULL,
    INDEX idx_held_out_ledger_goal (goal_id, agent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

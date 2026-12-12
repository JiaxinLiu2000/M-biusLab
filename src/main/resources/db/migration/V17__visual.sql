-- S15 Visual: versioned animated SVG icons, entity bindings and the versioned icon style guide.

CREATE TABLE IF NOT EXISTS icon (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    icon_id     VARCHAR(120) NOT NULL,
    version     INT          NOT NULL,
    name        VARCHAR(200) NOT NULL,
    kind_hint   VARCHAR(120) NOT NULL,
    svg         MEDIUMTEXT   NOT NULL,
    origin      VARCHAR(16)  NOT NULL,
    status      VARCHAR(16)  NOT NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)  NOT NULL,
    row_version INT          NOT NULL DEFAULT 0,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)  NULL,
    deleted_by  VARCHAR(80)  NULL,
    UNIQUE KEY uk_icon_version (icon_id, version),
    INDEX idx_icon_origin (origin, status),
    INDEX idx_icon_kind (kind_hint)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS icon_binding (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    entity_type VARCHAR(40)  NOT NULL,
    entity_id   VARCHAR(120) NOT NULL,
    icon_id     VARCHAR(120) NOT NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)  NOT NULL,
    row_version INT          NOT NULL DEFAULT 0,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)  NULL,
    deleted_by  VARCHAR(80)  NULL,
    UNIQUE KEY uk_icon_binding (entity_type, entity_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS icon_style_guide (
    version     INT          NOT NULL PRIMARY KEY,
    text        MEDIUMTEXT   NOT NULL,
    reason      VARCHAR(1000) NULL,
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_by  VARCHAR(80)  NOT NULL,
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    updated_by  VARCHAR(80)  NOT NULL,
    row_version INT          NOT NULL DEFAULT 0,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    deleted_at  DATETIME(3)  NULL,
    deleted_by  VARCHAR(80)  NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

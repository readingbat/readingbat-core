-- The evaluated content of each site, which a restarted server serves instead of evaluating it again.
-- Every row can be rebuilt from the site's content, so it is always safe to delete one.
CREATE TABLE content_snapshots
(
    id             BIGSERIAL PRIMARY KEY,
    created        TIMESTAMPTZ DEFAULT NOW(),
    updated        TIMESTAMPTZ DEFAULT NOW(),
    site_key       TEXT    NOT NULL,
    format_version INTEGER NOT NULL,
    snapshot_json  TEXT    NOT NULL,
    CONSTRAINT content_snapshots_unique UNIQUE (site_key)
);

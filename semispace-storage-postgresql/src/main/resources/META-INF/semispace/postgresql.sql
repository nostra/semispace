CREATE TABLE IF NOT EXISTS semispace_entry
(
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    entry_group text        NOT NULL,
    search      jsonb       NOT NULL,
    type        text        NOT NULL,
    content     jsonb       NOT NULL,
    live_until  timestamptz NOT NULL
);

COMMENT ON COLUMN semispace_entry.entry_group IS 'Class name of the entry';
COMMENT ON COLUMN semispace_entry.search IS 'Properties matched against templates';
COMMENT ON COLUMN semispace_entry.type IS 'Class to deserialize to';
COMMENT ON COLUMN semispace_entry.content IS 'Serialized entry';
COMMENT ON COLUMN semispace_entry.live_until IS 'End of lease';

CREATE INDEX IF NOT EXISTS semispace_entry_group ON semispace_entry (entry_group, id);

-- Search with properties. With fastupdate, new entries would be put in a list which each search reads from start to end.
CREATE INDEX IF NOT EXISTS semispace_entry_search ON semispace_entry USING gin (search jsonb_path_ops) WITH (fastupdate = off);

CREATE INDEX IF NOT EXISTS semispace_entry_live_until ON semispace_entry (live_until);

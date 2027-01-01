CREATE TABLE IF NOT EXISTS access_request (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    owner_name VARCHAR(128) NOT NULL,
    site VARCHAR(16) NOT NULL,
    purpose VARCHAR(160) NOT NULL,
    minutes INTEGER NOT NULL CHECK (minutes IN (15,30,60)),
    state VARCHAR(12) NOT NULL CHECK (state IN ('PENDING','APPROVED','DENIED','REVOKED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE,
    open_owner VARCHAR(64) UNIQUE,
    CHECK (open_owner IS NULL OR open_owner = owner_id)
);
CREATE INDEX IF NOT EXISTS by_owner ON access_request(owner_id,site,id);
CREATE TABLE IF NOT EXISTS audit_event (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    actor VARCHAR(128) NOT NULL,
    site VARCHAR(16) NOT NULL,
    action VARCHAR(32) NOT NULL,
    request_id BIGINT REFERENCES access_request(id)
);
CREATE INDEX IF NOT EXISTS by_site_time ON audit_event(site,occurred_at);

-- Nullable for historical events. W3C version 00 only, without baggage.
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS traceparent VARCHAR(55);
-- Audit rows are also durable outbox entries, including records from earlier releases.
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS attempts INTEGER DEFAULT 0 NOT NULL;
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS published_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS projected_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS duplicates INTEGER DEFAULT 0 NOT NULL;
CREATE INDEX IF NOT EXISTS audit_dispatch ON audit_event(projected_at, next_attempt_at, id);
CREATE TABLE IF NOT EXISTS audit_totals (
    site VARCHAR(16) NOT NULL,
    action VARCHAR(32) NOT NULL,
    hits BIGINT NOT NULL CHECK (hits > 0),
    PRIMARY KEY(site, action)
);

-- The runtime can consult this table but cannot change its own policy.
CREATE TABLE IF NOT EXISTS site_policy (
    site VARCHAR(16) PRIMARY KEY CHECK (site IN ('piura','lima')),
    suspended BOOLEAN NOT NULL,
    max_minutes INTEGER NOT NULL CHECK (max_minutes IN (15,30,60))
);
INSERT INTO site_policy SELECT 'piura', FALSE, 60 WHERE NOT EXISTS (SELECT 1 FROM site_policy WHERE site='piura');
INSERT INTO site_policy SELECT 'lima', FALSE, 60 WHERE NOT EXISTS (SELECT 1 FROM site_policy WHERE site='lima');
ALTER TABLE audit_event ADD COLUMN IF NOT EXISTS policy_reason VARCHAR(32);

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

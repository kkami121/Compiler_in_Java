CREATE TABLE IF NOT EXISTS review_usage (
    key_hash text NOT NULL,
    bucket timestamptz NOT NULL,
    requests integer NOT NULL,
    PRIMARY KEY (key_hash, bucket)
);

CREATE TABLE IF NOT EXISTS review_jobs (
    id uuid PRIMARY KEY,
    key_hash text NOT NULL,
    repository text,
    base_sha text,
    head_sha text,
    created_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL CHECK (status IN ('queued','running','completed','timed_out','failed')),
    attempts integer NOT NULL DEFAULT 0,
    available_at timestamptz NOT NULL DEFAULT now(),
    lease_until timestamptz,
    payload bytea,
    payload_expires timestamptz,
    finished_at timestamptz,
    result jsonb,
    sarif jsonb,
    error_code text,
    notify_at timestamptz,
    notify_attempts integer NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS review_ready ON review_jobs (available_at, created_at) WHERE status = 'queued';
CREATE INDEX IF NOT EXISTS review_leases ON review_jobs (lease_until) WHERE status = 'running';
CREATE INDEX IF NOT EXISTS review_expiry ON review_jobs (finished_at) WHERE finished_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS review_history ON review_jobs (key_hash, created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS review_notifications ON review_jobs (notify_at) WHERE notify_at IS NOT NULL;
ALTER TABLE review_jobs ADD COLUMN IF NOT EXISTS retention_hours integer;

CREATE TABLE IF NOT EXISTS github_installations (
    installation_id bigint PRIMARY KEY,
    state text NOT NULL CHECK (state IN ('active','suspended','deleted')),
    changed_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS github_policies (
    installation_id bigint REFERENCES github_installations,
    repository_id bigint NOT NULL,
    llm text NOT NULL DEFAULT 'off' CHECK (llm IN ('off','local','cloud')),
    retention_hours integer NOT NULL CHECK (retention_hours BETWEEN 1 AND 8760),
    PRIMARY KEY (installation_id, repository_id)
);
CREATE TABLE IF NOT EXISTS github_reviews (
    id uuid PRIMARY KEY,
    installation_id bigint NOT NULL REFERENCES github_installations,
    repository_id bigint NOT NULL,
    repository text NOT NULL,
    pr_number integer NOT NULL,
    base_sha text NOT NULL,
    head_sha text NOT NULL,
    retention_hours integer NOT NULL,
    check_id bigint,
    context jsonb,
    state text NOT NULL DEFAULT 'queued',
    attempts integer NOT NULL DEFAULT 0,
    available_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    UNIQUE (installation_id, repository_id, pr_number, base_sha, head_sha)
);
CREATE INDEX IF NOT EXISTS github_ready ON github_reviews(available_at) WHERE finished_at IS NULL;

CREATE TABLE IF NOT EXISTS review_llm_usage (
    key_hash text NOT NULL,
    month_start date NOT NULL,
    tokens bigint NOT NULL,
    cost_micros bigint NOT NULL,
    PRIMARY KEY (key_hash, month_start)
);

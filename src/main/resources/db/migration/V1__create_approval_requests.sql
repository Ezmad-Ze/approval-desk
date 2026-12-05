CREATE TABLE approval_requests (
    id uuid PRIMARY KEY,
    title varchar(120) NOT NULL CHECK (btrim(title) <> ''),
    details varchar(2000) NOT NULL CHECK (btrim(details) <> ''),
    requested_by text NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL DEFAULT 'PENDING',
    decided_by text,
    decided_at timestamptz,
    decision_note varchar(500),
    CONSTRAINT valid_request_state CHECK (
        (status = 'PENDING' AND decided_by IS NULL AND decided_at IS NULL AND decision_note IS NULL)
        OR
        (status IN ('APPROVED', 'REJECTED') AND decided_by IS NOT NULL AND decided_at IS NOT NULL)
    )
);

CREATE INDEX approval_requests_recent_idx ON approval_requests (requested_at DESC, id DESC);
CREATE INDEX approval_requests_owner_recent_idx ON approval_requests (requested_by, requested_at DESC, id DESC);

-- V5__batches.sql

CREATE TABLE batches (
    id              UUID        PRIMARY KEY,
    creator_id      BIGINT      NOT NULL REFERENCES users (id),
    approver_id     BIGINT      REFERENCES users (id),
    from_account_id BIGINT      NOT NULL REFERENCES accounts (id),
    idempotency_key TEXT        NOT NULL,
    status          TEXT        NOT NULL DEFAULT 'PENDING_APPROVAL',
    total_count     INT         NOT NULL CHECK (total_count > 0),
    total_amount    BIGINT      NOT NULL CHECK (total_amount > 0),
    success_count   INT         NOT NULL DEFAULT 0,
    failed_count    INT         NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT batches_idem_uq       UNIQUE (creator_id, idempotency_key),
    CONSTRAINT batches_status_chk    CHECK (status IN ('PENDING_APPROVAL', 'PROCESSING', 'COMPLETED', 'PARTIAL_FAILED', 'REJECTED')),
    CONSTRAINT batches_maker_checker CHECK (approver_id IS NULL OR approver_id <> creator_id)
);

CREATE TABLE batch_items (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id          UUID        NOT NULL REFERENCES batches (id) ON DELETE CASCADE,
    line_no           INT         NOT NULL,
    to_account_number TEXT        NOT NULL,
    amount            BIGINT      NOT NULL CHECK (amount > 0),
    status            TEXT        NOT NULL DEFAULT 'PENDING',
    transfer_id       UUID        REFERENCES transfers (id),
    failure_code      TEXT,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT batch_items_line_uq    UNIQUE (batch_id, line_no),
    CONSTRAINT batch_items_status_chk CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED'))
);

CREATE INDEX batch_items_pending_idx ON batch_items (batch_id, id) WHERE status = 'PENDING';

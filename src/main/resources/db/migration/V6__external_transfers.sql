-- V6__external_transfers.sql

INSERT INTO accounts (account_number, owner_id, type, allow_negative)
SELECT '000000000001', id, 'SYSTEM', FALSE FROM users WHERE phone = '+84000000000';

INSERT INTO accounts (account_number, owner_id, type, allow_negative)
SELECT '000000000002', id, 'SYSTEM', TRUE FROM users WHERE phone = '+84000000000';

CREATE TABLE external_transfers (
    id                  UUID        PRIMARY KEY,
    client_id           BIGINT      NOT NULL REFERENCES users (id),
    idempotency_key     TEXT        NOT NULL,
    request_hash        CHAR(64)    NOT NULL,
    from_account_id     BIGINT      NOT NULL REFERENCES accounts (id),
    bank_code           TEXT        NOT NULL,
    bank_account_number TEXT        NOT NULL,
    amount              BIGINT      NOT NULL CHECK (amount > 0 AND amount <= 1000000000000),
    status              TEXT        NOT NULL DEFAULT 'PENDING',
    failure_code        TEXT,
    hold_transfer_id    UUID        REFERENCES transfers (id),
    settle_transfer_id  UUID        REFERENCES transfers (id),
    refund_transfer_id  UUID        REFERENCES transfers (id),
    bank_reference      TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ext_transfers_idem_uq    UNIQUE (client_id, idempotency_key),
    CONSTRAINT ext_transfers_status_chk CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED', 'UNKNOWN'))
);

CREATE INDEX ext_transfers_reconcile_idx
    ON external_transfers (updated_at)
    WHERE status IN ('PENDING', 'UNKNOWN');

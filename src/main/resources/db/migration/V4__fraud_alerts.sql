-- V4__fraud_alerts.sql

CREATE TABLE alerts (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    rule_id     TEXT        NOT NULL,
    transfer_id UUID        NOT NULL REFERENCES transfers (id),
    account_id  BIGINT      NOT NULL REFERENCES accounts (id),
    severity    TEXT        NOT NULL DEFAULT 'HIGH',
    details     JSONB       NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT alerts_rule_transfer_uq UNIQUE (rule_id, transfer_id)
);

CREATE INDEX alerts_account_idx ON alerts (account_id, created_at DESC);

-- V2__transfers_ledger_outbox.sql

CREATE TABLE transfers (
    id              UUID        PRIMARY KEY,
    client_id       BIGINT      NOT NULL REFERENCES users (id),   -- lấy từ sub của JWT
    idempotency_key TEXT        NOT NULL,
    request_hash    CHAR(64)    NOT NULL,                          -- SHA-256 của chuỗi canonical
    from_id         BIGINT      NOT NULL REFERENCES accounts (id),
    to_id           BIGINT      NOT NULL REFERENCES accounts (id),
    amount          BIGINT      NOT NULL,
    status          TEXT        NOT NULL DEFAULT 'PENDING',
    failure_code    TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT transfers_idem_uq       UNIQUE (client_id, idempotency_key),
    CONSTRAINT transfers_idem_len_chk  CHECK (char_length(idempotency_key) BETWEEN 1 AND 128),
    CONSTRAINT transfers_amount_chk    CHECK (amount > 0 AND amount <= 1000000000000),
    CONSTRAINT transfers_accounts_chk  CHECK (from_id <> to_id),
    CONSTRAINT transfers_status_chk    CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED')),
    CONSTRAINT transfers_failure_chk   CHECK ((status = 'FAILED') = (failure_code IS NOT NULL))
);
CREATE INDEX transfers_from_idx    ON transfers (from_id, created_at);
CREATE INDEX transfers_to_idx      ON transfers (to_id, created_at);
CREATE INDEX transfers_pending_idx ON transfers (created_at) WHERE status = 'PENDING';

-- Giao dịch đã chốt (SUCCESS/FAILED) không được sửa; không giao dịch nào được xoá
CREATE FUNCTION transfers_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' OR OLD.status <> 'PENDING' THEN
        RAISE EXCEPTION 'giao dịch % đã chốt hoặc không được xoá', OLD.id;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER transfers_no_rewrite
    BEFORE UPDATE OR DELETE ON transfers
    FOR EACH ROW EXECUTE FUNCTION transfers_guard();

CREATE TABLE ledger_entries (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id   UUID        NOT NULL REFERENCES transfers (id),
    account_id    BIGINT      NOT NULL REFERENCES accounts (id),
    amount        BIGINT      NOT NULL,                  -- âm: trừ, dương: cộng
    balance_after BIGINT      NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ledger_amount_chk CHECK (amount <> 0),
    CONSTRAINT ledger_leg_uq     UNIQUE (transfer_id, account_id)  -- cũng là index theo transfer_id
);
CREATE INDEX ledger_account_idx ON ledger_entries (account_id, id DESC);

-- Sổ chỉ thêm: chặn UPDATE/DELETE/TRUNCATE ngay trong DB, không phụ thuộc quyền của user
CREATE FUNCTION ledger_forbid_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries là sổ chỉ thêm, không được %', TG_OP;
END $$;

CREATE TRIGGER ledger_no_update_delete
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_forbid_change();

CREATE TRIGGER ledger_no_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_forbid_change();

-- Bất biến 1: tổng bút toán của mỗi giao dịch bằng 0, kiểm tra khi commit
CREATE FUNCTION ledger_check_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE s BIGINT;
BEGIN
    SELECT COALESCE(SUM(amount), 0) INTO s
    FROM ledger_entries WHERE transfer_id = NEW.transfer_id;
    IF s <> 0 THEN
        RAISE EXCEPTION 'giao dịch % không cân bằng, tổng = %', NEW.transfer_id, s;
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER ledger_balanced_at_commit
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_check_balanced();

CREATE TABLE outbox (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id   BIGINT      NOT NULL REFERENCES accounts (id),  -- partition key của Kafka
    event_type   TEXT        NOT NULL,
    payload      JSONB       NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    attempts     INT         NOT NULL DEFAULT 0
);
CREATE INDEX outbox_unsent_idx ON outbox (id) WHERE published_at IS NULL;
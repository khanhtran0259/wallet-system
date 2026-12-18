-- money always int (VND)

CREATE TABLE users (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    phone         TEXT        NOT NULL,   -- use as username for login +84901234567
    email         TEXT        NOT NULL,   -- for getting OTP, ...
    full_name     TEXT        NOT NULL,
    password_hash TEXT        NOT NULL,
    role          TEXT        NOT NULL DEFAULT 'USER',
    status        TEXT        NOT NULL DEFAULT 'ACTIVE',
    verified_at   TIMESTAMPTZ,            -- NULL: verified or not
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT users_phone_uq        UNIQUE (phone),
    CONSTRAINT users_email_uq        UNIQUE (email),
    CONSTRAINT users_phone_chk       CHECK (phone ~ '^\+[1-9][0-9]{7,14}$'),
    CONSTRAINT users_email_lower_chk CHECK (email = lower(email)),
    CONSTRAINT users_full_name_chk   CHECK (length(btrim(full_name)) BETWEEN 1 AND 100),
    CONSTRAINT users_role_chk        CHECK (role IN ('USER', 'ADMIN', 'SYSTEM')),
    CONSTRAINT users_status_chk      CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED'))
);

CREATE TABLE refresh_tokens (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash CHAR(64)    NOT NULL,
    family_id  UUID        NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT refresh_tokens_hash_uq UNIQUE (token_hash)
);
CREATE INDEX refresh_tokens_user_idx   ON refresh_tokens (user_id);
CREATE INDEX refresh_tokens_family_idx ON refresh_tokens (family_id);
CREATE INDEX refresh_tokens_expiry_idx ON refresh_tokens (expires_at);

CREATE TABLE accounts (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_number TEXT        NOT NULL,                              -- user account number
    owner_id       BIGINT      NOT NULL REFERENCES users (id),
    type           TEXT        NOT NULL DEFAULT 'WALLET',
    currency       TEXT        NOT NULL DEFAULT 'VND',
    balance        BIGINT      NOT NULL DEFAULT 0,
    allow_negative BOOLEAN     NOT NULL DEFAULT FALSE,
    status         TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT accounts_number_uq      UNIQUE (account_number),
    CONSTRAINT accounts_number_chk     CHECK (account_number ~ '^[0-9]{12}$'),
    CONSTRAINT accounts_type_chk       CHECK (type IN ('WALLET', 'SYSTEM')),
    CONSTRAINT accounts_currency_chk   CHECK (currency = 'VND'),
    CONSTRAINT accounts_status_chk     CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    CONSTRAINT accounts_balance_chk    CHECK (allow_negative OR balance >= 0),
    -- only system account can be negative
    CONSTRAINT accounts_negative_chk   CHECK (NOT allow_negative OR type = 'SYSTEM')
);
CREATE INDEX accounts_owner_idx ON accounts (owner_id);
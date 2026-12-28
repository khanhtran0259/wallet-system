INSERT INTO users (phone, email, full_name, password_hash, role, status)
VALUES ('+84000000000', 'system@wallet.local', 'System', '!', 'SYSTEM', 'DISABLED');

INSERT INTO accounts (account_number, owner_id, type, allow_negative)
SELECT '000000000000', id, 'SYSTEM', TRUE FROM users WHERE phone = '+84000000000';
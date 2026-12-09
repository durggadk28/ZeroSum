-- ============================================================================
-- ZeroSum Sample Seed Data (Idempotent via INSERT IGNORE)
-- Scenario: 4 friends on a Goa Weekend Trip with 6 overlapping expenses
-- ============================================================================

-- 1. Four friends
INSERT IGNORE INTO users (id, name, email, upi_id) VALUES
    (1, 'Pranav Kalluri', 'pranav@zerosum.app', 'pranavrma@okaxis'),
    (2, 'Durgga DK',   'durgga@zerosum.app',  'dk@oksbi'),
    (3, 'Neha Sanka',   'neha@zerosum.app', 'nehaokicici'),
    (4, 'Raunak Singh',   'raunak@zerosum.app', 'raunak@ybl');

-- 2. Group
INSERT IGNORE INTO `groups` (id, name, created_by) VALUES
    (1, 'Goa Weekend Trip', 1);

-- 3. Group Members
INSERT IGNORE INTO group_members (group_id, user_id, role) VALUES
    (1, 1, 'ADMIN'),
    (1, 2, 'MEMBER'),
    (1, 3, 'MEMBER'),
    (1, 4, 'MEMBER');

-- 4. Six Overlapping Expenses
-- Net balances across all 6:
--   Aarav: +5,900.00 | Diya: +700.00 | Kabir: -2,500.00 | Meera: -4,100.00  (Sum = 0.00)
INSERT IGNORE INTO expenses (id, group_id, paid_by, title, category, total_amount) VALUES
    (1, 1, 1, 'Beachfront Villa Stay',  'Stay',       8000.00),
    (2, 1, 2, 'Self-Drive SUV & Fuel',  'Transport',  3600.00),
    (3, 1, 3, 'Seafood Shack Dinner',   'Food',       2400.00),
    (4, 1, 1, 'Parasailing & Kayaking', 'Activities', 2700.00),
    (5, 1, 4, 'Sunset Cafe & Coffee',   'Food',       1200.00),
    (6, 1, 2, 'Airport Cab & Tolls',    'Transport',  1500.00);

-- 5. Balanced Double-Entry Ledger Entries
-- Every expense writes 1 CREDIT for the payer (total_amount) and N DEBITs for participants (sum == total_amount).

-- Expense 1: Beachfront Villa Stay (8000.00 paid by Aarav, split 4 ways @ 2000.00)
INSERT IGNORE INTO ledger_entries (id, expense_id, settlement_id, user_id, entry_type, amount) VALUES
    (1, 1, NULL, 1, 'CREDIT', 8000.00),
    (2, 1, NULL, 1, 'DEBIT',  2000.00),
    (3, 1, NULL, 2, 'DEBIT',  2000.00),
    (4, 1, NULL, 3, 'DEBIT',  2000.00),
    (5, 1, NULL, 4, 'DEBIT',  2000.00);

-- Expense 2: Self-Drive SUV & Fuel (3600.00 paid by Diya, split 4 ways @ 900.00)
INSERT IGNORE INTO ledger_entries (id, expense_id, settlement_id, user_id, entry_type, amount) VALUES
    (6,  2, NULL, 2, 'CREDIT', 3600.00),
    (7,  2, NULL, 1, 'DEBIT',   900.00),
    (8,  2, NULL, 2, 'DEBIT',   900.00),
    (9,  2, NULL, 3, 'DEBIT',   900.00),
    (10, 2, NULL, 4, 'DEBIT',   900.00);

-- Expense 3: Seafood Shack Dinner (2400.00 paid by Kabir, split 4 ways @ 600.00)
INSERT IGNORE INTO ledger_entries (id, expense_id, settlement_id, user_id, entry_type, amount) VALUES
    (11, 3, NULL, 3, 'CREDIT', 2400.00),
    (12, 3, NULL, 1, 'DEBIT',   600.00),
    (13, 3, NULL, 2, 'DEBIT',   600.00),
    (14, 3, NULL, 3, 'DEBIT',   600.00),
    (15, 3, NULL, 4, 'DEBIT',   600.00);

-- Expense 4: Parasailing & Kayaking (2700.00 paid by Aarav, split 3 ways: Aarav, Kabir, Meera @ 900.00)
INSERT IGNORE INTO ledger_entries (id, expense_id, settlement_id, user_id, entry_type, amount) VALUES
    (16, 4, NULL, 1, 'CREDIT', 2700.00),
    (17, 4, NULL, 1, 'DEBIT',   900.00),
    (18, 4, NULL, 3, 'DEBIT',   900.00),
    (19, 4, NULL, 4, 'DEBIT',   900.00);

-- Expense 5: Sunset Cafe & Coffee (1200.00 paid by Meera, split 3 ways: Aarav, Diya, Meera @ 400.00)
INSERT IGNORE INTO ledger_entries (id, expense_id, settlement_id, user_id, entry_type, amount) VALUES
    (20, 5, NULL, 4, 'CREDIT', 1200.00),
    (21, 5, NULL, 1, 'DEBIT',   400.00),
    (22, 5, NULL, 2, 'DEBIT',   400.00),
    (23, 5, NULL, 4, 'DEBIT',   400.00);

-- Expense 6: Airport Cab & Tolls (1500.00 paid by Diya, split 3 ways: Diya, Kabir, Meera @ 500.00)
INSERT IGNORE INTO ledger_entries (id, expense_id, settlement_id, user_id, entry_type, amount) VALUES
    (24, 6, NULL, 2, 'CREDIT', 1500.00),
    (25, 6, NULL, 2, 'DEBIT',   500.00),
    (26, 6, NULL, 3, 'DEBIT',   500.00),
    (27, 6, NULL, 4, 'DEBIT',   500.00);

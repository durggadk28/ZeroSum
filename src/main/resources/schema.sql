-- ============================================================================
-- ZeroSum Relational Database Schema (MySQL 8.0+)
-- Double-Entry Split-Expense & Debt-Simplification Ledger
-- ============================================================================

-- 1. Users table
CREATE TABLE IF NOT EXISTS users (
    id      BIGINT AUTO_INCREMENT PRIMARY KEY,
    name    VARCHAR(100) NOT NULL,
    email   VARCHAR(150) NOT NULL UNIQUE,
    upi_id  VARCHAR(100) NOT NULL
) ENGINE=InnoDB;

-- 2. Groups table (backticks required because GROUPS is a reserved keyword in MySQL 8.0+)
CREATE TABLE IF NOT EXISTS `groups` (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(120) NOT NULL,
    created_by  BIGINT NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_groups_created_by
        FOREIGN KEY (created_by) REFERENCES users(id)
) ENGINE=InnoDB;

-- 3. Group Members junction table (Many-to-Many between groups and users)
CREATE TABLE IF NOT EXISTS group_members (
    group_id  BIGINT NOT NULL,
    user_id   BIGINT NOT NULL,
    role      ENUM('ADMIN', 'MEMBER') NOT NULL DEFAULT 'MEMBER',
    PRIMARY KEY (group_id, user_id),
    CONSTRAINT fk_group_members_group
        FOREIGN KEY (group_id) REFERENCES `groups`(id) ON DELETE CASCADE,
    CONSTRAINT fk_group_members_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 4. Expenses table (represents the real-world payment event)
CREATE TABLE IF NOT EXISTS expenses (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    group_id      BIGINT NOT NULL,
    paid_by       BIGINT NOT NULL,
    title         VARCHAR(180) NOT NULL,
    category      VARCHAR(60) NOT NULL,
    total_amount  DECIMAL(12, 2) NOT NULL,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_expenses_positive_amount CHECK (total_amount > 0),
    CONSTRAINT fk_expenses_group
        FOREIGN KEY (group_id) REFERENCES `groups`(id) ON DELETE CASCADE,
    CONSTRAINT fk_expenses_paid_by
        FOREIGN KEY (paid_by) REFERENCES users(id)
) ENGINE=InnoDB;

-- 5. Settlements table (defined before ledger_entries so ledger_entries can reference settlements)
CREATE TABLE IF NOT EXISTS settlements (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    group_id    BIGINT NOT NULL,
    payer_id    BIGINT NOT NULL,
    payee_id    BIGINT NOT NULL,
    amount      DECIMAL(12, 2) NOT NULL,
    utr_number  VARCHAR(64) NULL,
    status      ENUM('PENDING', 'CONFIRMED', 'DISPUTED') NOT NULL DEFAULT 'PENDING',
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_settlements_positive_amount CHECK (amount > 0),
    CONSTRAINT chk_settlements_distinct_parties CHECK (payer_id <> payee_id),
    CONSTRAINT fk_settlements_group
        FOREIGN KEY (group_id) REFERENCES `groups`(id) ON DELETE CASCADE,
    CONSTRAINT fk_settlements_payer
        FOREIGN KEY (payer_id) REFERENCES users(id),
    CONSTRAINT fk_settlements_payee
        FOREIGN KEY (payee_id) REFERENCES users(id)
) ENGINE=InnoDB;

-- 6. Double-Entry Ledger table (enforces zero-sum accounting: SUM(CREDIT) == SUM(DEBIT) per transaction)
CREATE TABLE IF NOT EXISTS ledger_entries (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    expense_id     BIGINT NULL,
    settlement_id  BIGINT NULL,
    user_id        BIGINT NOT NULL,
    entry_type     ENUM('DEBIT', 'CREDIT') NOT NULL,
    amount         DECIMAL(12, 2) NOT NULL,
    CONSTRAINT chk_ledger_positive_amount CHECK (amount > 0),
    CONSTRAINT chk_ledger_single_source CHECK (
        (expense_id IS NOT NULL AND settlement_id IS NULL)
        OR (expense_id IS NULL AND settlement_id IS NOT NULL)
    ),
    CONSTRAINT fk_ledger_expense
        FOREIGN KEY (expense_id) REFERENCES expenses(id) ON DELETE CASCADE,
    CONSTRAINT fk_ledger_settlement
        FOREIGN KEY (settlement_id) REFERENCES settlements(id) ON DELETE CASCADE,
    CONSTRAINT fk_ledger_user
        FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;

-- 7. Immutable Audit Logs table (populated automatically by MySQL triggers)
CREATE TABLE IF NOT EXISTS audit_logs (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    table_name   VARCHAR(64) NOT NULL,
    record_id    BIGINT NOT NULL,
    action_type  ENUM('INSERT', 'UPDATE', 'DELETE') NOT NULL,
    old_value    JSON NULL,
    new_value    JSON NULL,
    changed_at   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

-- ============================================================================
-- MySQL Audit Triggers on `expenses`
-- Single-statement triggers avoid custom DELIMITER blocks so they work cleanly
-- in both MySQL CLI/Workbench and Spring Boot's SQL initializer.
-- ============================================================================

DROP TRIGGER IF EXISTS trg_expenses_after_update;

CREATE TRIGGER trg_expenses_after_update
AFTER UPDATE ON expenses
FOR EACH ROW
INSERT INTO audit_logs (table_name, record_id, action_type, old_value, new_value)
VALUES (
    'expenses',
    OLD.id,
    'UPDATE',
    JSON_OBJECT(
        'group_id', OLD.group_id,
        'paid_by', OLD.paid_by,
        'title', OLD.title,
        'category', OLD.category,
        'total_amount', OLD.total_amount
    ),
    JSON_OBJECT(
        'group_id', NEW.group_id,
        'paid_by', NEW.paid_by,
        'title', NEW.title,
        'category', NEW.category,
        'total_amount', NEW.total_amount
    )
);

DROP TRIGGER IF EXISTS trg_expenses_after_delete;

CREATE TRIGGER trg_expenses_after_delete
AFTER DELETE ON expenses
FOR EACH ROW
INSERT INTO audit_logs (table_name, record_id, action_type, old_value, new_value)
VALUES (
    'expenses',
    OLD.id,
    'DELETE',
    JSON_OBJECT(
        'group_id', OLD.group_id,
        'paid_by', OLD.paid_by,
        'title', OLD.title,
        'category', OLD.category,
        'total_amount', OLD.total_amount
    ),
    NULL
);

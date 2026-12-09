# ZeroSum

> Smart Split-Expense and Debt-Simplification Ledger built with Java 21, Spring Boot 3.4.5, Spring JDBC, and MySQL 8.0+.

ZeroSum models group expenses and settlements using a double-entry ledger (`CREDIT` / `DEBIT` entries) and simplifies overlapping pairwise debts into at most $N - 1$ transfers using a Min-Cash-Flow algorithm.

---

## Features

- **Double-Entry Accounting (`ledger_entries`)**
  - Every expense atomically records one `CREDIT` for the payer and balanced `DEBIT` splits for participants inside a single JDBC transaction (`JdbcTransactionExecutor`).
  - Every confirmed settlement atomically records a `CREDIT` for the payer and a `DEBIT` for the payee using `SELECT ... FOR UPDATE` row locking.

- **Min-Cash-Flow Debt Simplification (`DebtSimplifierService`)**
  - Converts net balances to integer paise to avoid floating-point drift and pairs net creditors with net debtors via two max-heaps (`PriorityQueue`) to produce at most $N - 1$ transfers.
  - Compares unsimplified pairwise debts (`rawDebts`) against simplified transfers (`simplifiedTransfers`) on the dashboard.

- **Immutable Audit Trail (`audit_logs`)**
  - MySQL `AFTER UPDATE` and `AFTER DELETE` triggers on `expenses` automatically record JSON before/after snapshots in `audit_logs`.

- **Interactive Dashboard UI (`src/main/resources/static/`)**
  - Displays group spend KPIs, member net balances, category spend breakdown, Before vs. After debt simplification, expense splits, settlement status, and audit logs.
  - Includes UPI payment link previews (`upi://pay?...`) for simplified transfers.

---

## Tech Stack

- **Backend:** Java 21, Spring Boot 3.4.5 (`spring-boot-starter-web`, `spring-boot-starter-jdbc`)
- **Database:** MySQL 8.0+ (`mysql-connector-j`, HikariCP)
- **Frontend:** Vanilla HTML, CSS, and JavaScript (`src/main/resources/static/`)

---

## Getting Started

### Prerequisites

- **JDK 21** or higher
- **Maven 3.9+** (or included `./mvnw` wrapper)
- **MySQL 8.0+**

### Installation & Setup

1. **Clone the repository**
   ```bash
   git clone [https://github.com/your-username/zerosum.git](https://github.com/your-username/zerosum.git)
   cd zerosum

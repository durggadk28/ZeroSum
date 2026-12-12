# ZeroSum — Shared Expense Web and Mobile App

ZeroSum is a full-stack learning project for splitting group expenses and tracking balances. It includes a browser dashboard and Android/iPhone client, backed by a Spring Boot API and a MySQL-compatible database. A double-entry ledger records expenses and settlements, then nets each member's balance into suggested transfers.

> This is a local demo, not a payment processor. UPI links hand off to a payment app; the app does not verify bank payments. Demo confirmation only simulates receipt.

## Features

- Add expenses with equal or custom participant shares.
- Store expense and ledger rows in one explicit JDBC transaction.
- Show member balances, category totals, and expense splits.
- Compare gross expense split IOUs with transfers derived from current net balances.
- Initiate pending settlements and manually confirm them in the demo sandbox.
- Log expense edits and deletions using MySQL triggers.
- Create UPI deep links and QR codes for payment handoff.

## Technology

- Java 21, Spring Boot 3.4.5, Maven
- Spring Web and raw JDBC with MySQL Connector/J
- MySQL 8.0.16+ or compatible MariaDB (XAMPP is suitable for local development)
- Web dashboard: vanilla HTML, CSS, and JavaScript
- Mobile client: Expo, React Native, TypeScript, and npm

## Project structure

```text
src/main/java/com/zerosum/
  controller/    REST endpoints
  exception/     API errors and HTTP error responses
  model/         Request and response records
  repository/    Prepared statements and JDBC transactions
  service/       Expense rules, dashboard assembly, settlements, debt netting
src/main/resources/
  schema.sql     Tables, keys, constraints, audit triggers
  seed.sql       Four sample members and six trip expenses
  static/        Dashboard HTML, CSS, and JavaScript
src/test/        Unit tests for expense validation and debt simplification
mobile/
  App.tsx        Android and iPhone app
  app.json       Expo app identity and native settings
  assets/        App icon and splash assets
```

## Data model

```mermaid
erDiagram
  users ||--o{ groups : creates
  users ||--o{ group_members : joins
  groups ||--o{ group_members : contains
  groups ||--o{ expenses : records
  users ||--o{ expenses : pays
  expenses ||--o{ ledger_entries : posts
  settlements ||--o{ ledger_entries : posts
  users ||--o{ ledger_entries : owns
  groups ||--o{ settlements : includes
  users ||--o{ settlements : pays
  users ||--o{ settlements : receives
```

## Run locally

1. Install JDK 21, Maven 3.9+, and MySQL 8.0.16+.
2. Create a local database and user, or use a MySQL account allowed to create the `zerosum` database. For example, in MySQL:

   ```sql
   CREATE DATABASE zerosum;
   CREATE USER 'zerosum'@'localhost' IDENTIFIED BY 'change-this-password';
   GRANT ALL PRIVILEGES ON zerosum.* TO 'zerosum'@'localhost';
   ```

3. Set the connection environment variables in your terminal. The defaults target a local `root` account with an empty password; prefer a dedicated local account:

   ```powershell
   $env:ZEROSUM_DB_URL = 'jdbc:mysql://localhost:3306/zerosum?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC'
   $env:ZEROSUM_DB_USER = 'zerosum'
   $env:ZEROSUM_DB_PASSWORD = 'change-this-password'
   ```

4. Start the application from the project folder:

   ```powershell
   mvn spring-boot:run
   ```

5. Open <http://localhost:8080>. The SQL initializer creates the schema and inserts the sample trip data at startup. It runs on every startup; seed rows use fixed IDs and `INSERT IGNORE`, so edits to existing seed rows are not applied automatically.

## API overview

| Method | Route | Purpose |
| --- | --- | --- |
| `GET` | `/api/groups/{id}/dashboard` | Group balances, expenses, gross split IOUs, simplified transfers, settlements, categories, and audit log |
| `POST` | `/api/groups/{id}/expenses` | Create an expense and balanced ledger rows atomically |
| `PUT` | `/api/expenses/{id}` | Edit an expense title or category |
| `DELETE` | `/api/expenses/{id}` | Delete an expense before any settlement in its group has been confirmed |
| `POST` | `/api/settlements` | Create a pending settlement if the payer and payee have unreserved balances |
| `POST` | `/api/settlements/{id}/confirm` | Demo-only manual confirmation and ledger posting |

Example expense request:

```json
{
  "paidBy": 1,
  "title": "Dinner",
  "category": "Food",
  "totalAmount": 1200.00,
  "participantIds": [1, 2, 3]
}
```

For custom shares, send `customSplits` as an object keyed by member ID. Shares must be positive and sum exactly to the total. An explicitly empty participant list or custom split is rejected.

## Ledger and settlement behavior

- An expense posts one `CREDIT` for the payer and `DEBIT` entries for participants. Their amounts must sum to the expense total.
- A confirmed settlement posts a `CREDIT` for the payer and `DEBIT` for the payee, reducing the debtor's negative balance and creditor's positive balance.
- Pending settlements reserve each participant's current owed or receivable balance. Creation and confirmation lock the group row so concurrent settlement requests cannot reserve the same amount.
- Confirmed settlements change the simplified transfer list. The raw list is deliberately the gross set of expense split IOUs before applying settlements or netting; the dashboard labels this distinction.
- Deleting expenses is blocked after a group has any confirmed settlement. This protects the ledger from deleting the original expense while retaining payment history. Editing titles and categories remains available.
- The greedy max-heap algorithm returns at most `N - 1` transfers. It is a practical minimization heuristic and does not promise a globally minimum transfer count for every possible balance set.

## Demo and security limits

The UPI link and QR encode a payment request; they do not prove that payment occurred. With **Demo sandbox** enabled, the UI allows a manual pending-to-confirmed transition for learning and local demos. With it disabled, the UI still offers UPI handoff but hides the manual confirmation action. To disable the confirmation endpoint at the server, set `ZEROSUM_DEMO_CONFIRMATIONS_ENABLED=false`. The confirmation API itself is not authenticated, so do not expose this demo application to untrusted users or treat it as a real ledger. Production use needs authentication, authorization, verified payment callbacks, database migrations, and deployment-grade secret management.

The QR library is loaded from cdnjs, so QR display needs internet access. The UPI link remains available if that script cannot load.

## Mobile app (Android and iPhone)

The Expo/React Native client lives in `mobile/` and uses the same Spring Boot API. It currently supports group balances, simplified transfers, recent expenses, equal-split expense creation, and demo or UPI handoff settlements. Custom split entry and expense editing remain on the web dashboard.

1. Start MySQL or XAMPP MySQL, then start the Spring Boot backend using the database settings above.
2. In `mobile/`, copy `.env.example` to `.env` and set `EXPO_PUBLIC_API_BASE_URL` for the device you are using:
   - Android phone over USB: `http://127.0.0.1:8080`. Enable USB debugging, connect the phone, then run `adb reverse tcp:8080 tcp:8080` from the computer.
   - Physical phone using Expo Go over Wi-Fi: use the computer's LAN IPv4 address, such as `http://192.168.1.10:8080`. Keep both devices on the same Wi-Fi and allow inbound port `8080` through Windows Firewall.
   - Android emulator: `http://10.0.2.2:8080`.
   - iOS simulator: `http://localhost:8080`.
3. Install dependencies and run the client:

   ```powershell
   cd mobile
   npm install
   npm start       # Expo Go or simulator
   ```

   For a native Android development build installed over USB, connect the phone with USB debugging enabled and run `npm run android`. Expo builds, installs, and launches the app. Keep the computer and USB connection available while developing; the app loads its JavaScript bundle from the Metro server on the computer. On Windows, if CMake/Ninja reports path errors under OneDrive, build from a short local path such as `C:\ZeroSum`. iOS native builds require macOS and Xcode.

   `npm run typecheck` checks the TypeScript client. The local `.env` file is ignored by Git; do not commit database passwords or other secrets.

The mobile app calls the backend over the network; the database remains on the server computer. Android and iPhone builds share this Expo codebase. App Store or Play Store distribution still requires platform signing and build configuration.

## Tests

Run the unit tests with:

```powershell
mvn test
```

The current tests cover split validation, debt simplification, and the server switch that disables demo confirmations. Database and browser end-to-end flows need a running MySQL instance and are not yet automated.

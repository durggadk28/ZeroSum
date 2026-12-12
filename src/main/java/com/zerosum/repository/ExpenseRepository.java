package com.zerosum.repository;

import com.zerosum.exception.ApiException;
import com.zerosum.model.ExpenseSplitDetail;
import com.zerosum.model.ExpenseView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class ExpenseRepository {

    private final DataSource dataSource;
    private final JdbcTransactionExecutor txExecutor;

    public ExpenseRepository(DataSource dataSource, JdbcTransactionExecutor txExecutor) {
        this.dataSource = dataSource;
        this.txExecutor = txExecutor;
    }

    public List<ExpenseView> findExpensesWithSplits(long groupId) {
        String expenseSql = """
                SELECT e.id, e.group_id, e.paid_by, u.name AS paid_by_name,
                       e.title, e.category, e.total_amount, e.created_at
                FROM expenses e
                JOIN users u ON e.paid_by = u.id
                WHERE e.group_id = ?
                ORDER BY e.created_at DESC, e.id DESC
                """;
        String splitSql = """
                SELECT l.expense_id, l.user_id, u.name AS user_name, l.amount
                FROM ledger_entries l
                JOIN expenses e ON l.expense_id = e.id
                JOIN users u ON l.user_id = u.id
                WHERE e.group_id = ? AND l.entry_type = 'DEBIT'
                ORDER BY l.expense_id DESC, l.user_id ASC
                """;

        return txExecutor.executeReadOnly(conn -> {
            Map<Long, List<ExpenseSplitDetail>> splitsByExpense = new LinkedHashMap<>();
            List<ExpenseView> expenses = new ArrayList<>();

            try (PreparedStatement splitPs = conn.prepareStatement(splitSql)) {
                splitPs.setLong(1, groupId);
                try (ResultSet rs = splitPs.executeQuery()) {
                    while (rs.next()) {
                        long expenseId = rs.getLong("expense_id");
                        splitsByExpense
                                .computeIfAbsent(expenseId, k -> new ArrayList<>())
                                .add(new ExpenseSplitDetail(
                                        rs.getLong("user_id"),
                                        rs.getString("user_name"),
                                        rs.getBigDecimal("amount").setScale(2, RoundingMode.HALF_UP)
                                ));
                    }
                }
            }

            try (PreparedStatement expPs = conn.prepareStatement(expenseSql)) {
                expPs.setLong(1, groupId);
                try (ResultSet rs = expPs.executeQuery()) {
                    while (rs.next()) {
                        long expenseId = rs.getLong("id");
                        Timestamp ts = rs.getTimestamp("created_at");
                        Instant createdAt = ts != null ? ts.toInstant() : Instant.now();
                        expenses.add(new ExpenseView(
                                expenseId,
                                rs.getLong("group_id"),
                                rs.getLong("paid_by"),
                                rs.getString("paid_by_name"),
                                rs.getString("title"),
                                rs.getString("category"),
                                rs.getBigDecimal("total_amount").setScale(2, RoundingMode.HALF_UP),
                                createdAt,
                                List.copyOf(splitsByExpense.getOrDefault(expenseId, List.of()))
                        ));
                    }
                }
            }
            return expenses;
        });
    }

    /**
     * Atomically inserts the expense row and its balanced double-entry ledger rows
     * (1 CREDIT for payer + N DEBITs for participants) inside a single JDBC transaction.
     */
    public long createExpenseAtomically(
            long groupId,
            long paidBy,
            String title,
            String category,
            BigDecimal totalAmount,
            Map<Long, BigDecimal> debitSplits
    ) {
        return txExecutor.execute(conn -> {
            lockGroup(conn, groupId);
            BigDecimal debitSum = debitSplits.values().stream()
                    .reduce(BigDecimal.ZERO, (sum, amount) -> sum.add(amount));
            if (debitSum.compareTo(totalAmount) != 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Zero-sum invariant violated: debits (" + debitSum + ") != total (" + totalAmount + ")");
            }

            String insertExpenseSql = """
                    INSERT INTO expenses (group_id, paid_by, title, category, total_amount)
                    VALUES (?, ?, ?, ?, ?)
                    """;
            long expenseId;
            try (PreparedStatement ps = conn.prepareStatement(insertExpenseSql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, groupId);
                ps.setLong(2, paidBy);
                ps.setString(3, title);
                ps.setString(4, category);
                ps.setBigDecimal(5, totalAmount);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) {
                        throw new SQLException("Failed to retrieve generated expense ID");
                    }
                    expenseId = keys.getLong(1);
                }
            }

            String insertLedgerSql = """
                    INSERT INTO ledger_entries (expense_id, settlement_id, user_id, entry_type, amount)
                    VALUES (?, NULL, ?, ?, ?)
                    """;
            try (PreparedStatement ps = conn.prepareStatement(insertLedgerSql)) {
                // 1. Payer CREDIT entry for the full amount fronted
                ps.setLong(1, expenseId);
                ps.setLong(2, paidBy);
                ps.setString(3, "CREDIT");
                ps.setBigDecimal(4, totalAmount);
                ps.addBatch();

                // 2. Participant DEBIT entries summing to totalAmount
                for (Map.Entry<Long, BigDecimal> split : debitSplits.entrySet()) {
                    ps.setLong(1, expenseId);
                    ps.setLong(2, split.getKey());
                    ps.setString(3, "DEBIT");
                    ps.setBigDecimal(4, split.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }

            return expenseId;
        });
    }

    public boolean updateExpense(long expenseId, String title, String category) {
        String sql = "UPDATE expenses SET title = ?, category = ? WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setString(2, category);
            ps.setLong(3, expenseId);
            return ps.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to update expense: " + ex.getMessage());
        }
    }

    public boolean deleteExpense(long expenseId) {
        return txExecutor.execute(conn -> {
            long groupId;
            try (PreparedStatement find = conn.prepareStatement("SELECT group_id FROM expenses WHERE id = ?")) {
                find.setLong(1, expenseId);
                try (ResultSet rs = find.executeQuery()) {
                    if (!rs.next()) {
                        return false;
                    }
                    groupId = rs.getLong("group_id");
                }
            }
            lockGroup(conn, groupId);
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT 1 FROM settlements WHERE group_id = ? AND status = 'CONFIRMED' LIMIT 1")) {
                ps.setLong(1, groupId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        throw new ApiException(HttpStatus.CONFLICT,
                                "Expenses cannot be deleted after a settlement is confirmed; this protects the ledger history");
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM expenses WHERE id = ?")) {
                ps.setLong(1, expenseId);
                return ps.executeUpdate() > 0;
            }
        });
    }

    private void lockGroup(Connection conn, long groupId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT id FROM `groups` WHERE id = ? FOR UPDATE")) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new ApiException(HttpStatus.NOT_FOUND, "Group #" + groupId + " not found");
                }
            }
        }
    }
}

package com.zerosum.repository;

import com.zerosum.exception.ApiException;
import com.zerosum.model.SettlementView;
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
import java.util.List;

@Repository
public class SettlementRepository {

    private static final String SELECT_SETTLEMENT_VIEW = """
            SELECT s.id, s.group_id, s.payer_id, payer.name AS payer_name,
                   s.payee_id, payee.name AS payee_name, payee.upi_id AS payee_upi_id,
                   s.amount, s.utr_number, s.status, s.created_at
            FROM settlements s
            JOIN users payer ON s.payer_id = payer.id
            JOIN users payee ON s.payee_id = payee.id
            """;

    private final DataSource dataSource;
    private final JdbcTransactionExecutor txExecutor;

    public SettlementRepository(DataSource dataSource, JdbcTransactionExecutor txExecutor) {
        this.dataSource = dataSource;
        this.txExecutor = txExecutor;
    }

    public List<SettlementView> findSettlementsByGroup(long groupId) {
        String sql = SELECT_SETTLEMENT_VIEW + " WHERE s.group_id = ? ORDER BY s.created_at DESC, s.id DESC";
        List<SettlementView> settlements = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    settlements.add(mapSettlementRow(rs));
                }
            }
            return settlements;
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to load settlements: " + ex.getMessage());
        }
    }

    public boolean hasPendingSettlementBetween(long groupId, long payerId, long payeeId) {
        String sql = """
                SELECT 1
                FROM settlements
                WHERE group_id = ? AND payer_id = ? AND payee_id = ? AND status = 'PENDING'
                LIMIT 1
                """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, payerId);
            ps.setLong(3, payeeId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to check pending settlements: " + ex.getMessage());
        }
    }

    public SettlementView createPendingSettlement(
            long groupId,
            long payerId,
            long payeeId,
            BigDecimal amount,
            String utrNumber
    ) {
        return txExecutor.execute(conn -> {
            lockGroup(conn, groupId);
            if (!isGroupMember(conn, groupId, payerId) || !isGroupMember(conn, groupId, payeeId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Both payer and payee must belong to group #" + groupId);
            }
            if (hasPendingSettlementBetween(conn, groupId, payerId, payeeId)) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "A pending settlement already exists between payer #" + payerId + " and payee #" + payeeId);
            }

            BigDecimal payerBalance = findNetBalance(conn, groupId, payerId);
            BigDecimal payeeBalance = findNetBalance(conn, groupId, payeeId);
            BigDecimal payerReserved = findPendingAmount(conn, groupId, payerId, true);
            BigDecimal payeeReserved = findPendingAmount(conn, groupId, payeeId, false);
            if (payerBalance.compareTo(BigDecimal.ZERO) >= 0
                    || amount.add(payerReserved).compareTo(payerBalance.abs()) > 0) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Settlement exceeds the payer's unreserved owed balance");
            }
            if (payeeBalance.compareTo(BigDecimal.ZERO) <= 0
                    || amount.add(payeeReserved).compareTo(payeeBalance) > 0) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Settlement exceeds the payee's unreserved receivable balance");
            }

            String insertSql = """
                    INSERT INTO settlements (group_id, payer_id, payee_id, amount, utr_number, status)
                    VALUES (?, ?, ?, ?, ?, 'PENDING')
                    """;
            long settlementId;
            try (PreparedStatement ps = conn.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, groupId);
                ps.setLong(2, payerId);
                ps.setLong(3, payeeId);
                ps.setBigDecimal(4, amount);
                ps.setString(5, utrNumber);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) {
                        throw new SQLException("Failed to retrieve generated settlement ID");
                    }
                    settlementId = keys.getLong(1);
                }
            }
            return findById(conn, settlementId);
        });
    }

    /**
     * Atomically transitions a PENDING settlement to CONFIRMED and writes the two balanced
     * double-entry ledger rows (payer CREDIT, payee DEBIT) inside one ACID transaction.
     */
    public SettlementView confirmSettlementAtomically(long settlementId, String utrNumber) {
        return txExecutor.execute(conn -> {
            long groupId;
            try (PreparedStatement groupPs = conn.prepareStatement("SELECT group_id FROM settlements WHERE id = ?")) {
                groupPs.setLong(1, settlementId);
                try (ResultSet rs = groupPs.executeQuery()) {
                    if (!rs.next()) {
                        throw new ApiException(HttpStatus.NOT_FOUND, "Settlement #" + settlementId + " not found");
                    }
                    groupId = rs.getLong("group_id");
                }
            }
            lockGroup(conn, groupId);

            String lockSql = """
                    SELECT payer_id, payee_id, amount, status
                    FROM settlements
                    WHERE id = ?
                    FOR UPDATE
                    """;
            long payerId;
            long payeeId;
            BigDecimal amount;
            String currentStatus;

            try (PreparedStatement lockPs = conn.prepareStatement(lockSql)) {
                lockPs.setLong(1, settlementId);
                try (ResultSet rs = lockPs.executeQuery()) {
                    if (!rs.next()) {
                        throw new ApiException(HttpStatus.NOT_FOUND, "Settlement #" + settlementId + " not found");
                    }
                    payerId = rs.getLong("payer_id");
                    payeeId = rs.getLong("payee_id");
                    amount = rs.getBigDecimal("amount").setScale(2, RoundingMode.HALF_UP);
                    currentStatus = rs.getString("status");
                }
            }

            if (!"PENDING".equalsIgnoreCase(currentStatus)) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Settlement #" + settlementId + " cannot be confirmed because status is " + currentStatus);
            }

            BigDecimal payerBalance = findNetBalance(conn, groupId, payerId);
            BigDecimal payeeBalance = findNetBalance(conn, groupId, payeeId);
            BigDecimal otherPayerReservations = findPendingAmountExcluding(conn, groupId, payerId, true, settlementId);
            BigDecimal otherPayeeReservations = findPendingAmountExcluding(conn, groupId, payeeId, false, settlementId);
            if (payerBalance.compareTo(BigDecimal.ZERO) >= 0
                    || amount.add(otherPayerReservations).compareTo(payerBalance.abs()) > 0
                    || payeeBalance.compareTo(BigDecimal.ZERO) <= 0
                    || amount.add(otherPayeeReservations).compareTo(payeeBalance) > 0) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Settlement is no longer covered by the current unreserved group balances");
            }

            String updateSql = """
                    UPDATE settlements
                    SET status = 'CONFIRMED',
                        utr_number = COALESCE(?, utr_number)
                    WHERE id = ?
                    """;
            try (PreparedStatement updatePs = conn.prepareStatement(updateSql)) {
                updatePs.setString(1, utrNumber);
                updatePs.setLong(2, settlementId);
                updatePs.executeUpdate();
            }

            String ledgerSql = """
                    INSERT INTO ledger_entries (expense_id, settlement_id, user_id, entry_type, amount)
                    VALUES (NULL, ?, ?, ?, ?)
                    """;
            try (PreparedStatement ledgerPs = conn.prepareStatement(ledgerSql)) {
                // Payer sent cash -> CREDIT reduces payer's debt toward 0
                ledgerPs.setLong(1, settlementId);
                ledgerPs.setLong(2, payerId);
                ledgerPs.setString(3, "CREDIT");
                ledgerPs.setBigDecimal(4, amount);
                ledgerPs.addBatch();

                // Payee received cash -> DEBIT reduces payee's receivable toward 0
                ledgerPs.setLong(1, settlementId);
                ledgerPs.setLong(2, payeeId);
                ledgerPs.setString(3, "DEBIT");
                ledgerPs.setBigDecimal(4, amount);
                ledgerPs.addBatch();

                ledgerPs.executeBatch();
            }

            return findById(conn, settlementId);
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

    private boolean isGroupMember(Connection conn, long groupId, long userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM group_members WHERE group_id = ? AND user_id = ?")) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean hasPendingSettlementBetween(Connection conn, long groupId, long payerId, long payeeId)
            throws SQLException {
        String sql = "SELECT 1 FROM settlements WHERE group_id = ? AND payer_id = ? AND payee_id = ? AND status = 'PENDING' LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, payerId);
            ps.setLong(3, payeeId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private BigDecimal findNetBalance(Connection conn, long groupId, long userId) throws SQLException {
        String sql = """
                SELECT COALESCE(SUM(CASE WHEN l.entry_type = 'CREDIT' THEN l.amount ELSE -l.amount END), 0.00)
                FROM ledger_entries l
                LEFT JOIN expenses e ON e.id = l.expense_id
                LEFT JOIN settlements s ON s.id = l.settlement_id
                WHERE l.user_id = ? AND (e.group_id = ? OR s.group_id = ?)
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setLong(2, groupId);
            ps.setLong(3, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1).setScale(2, RoundingMode.HALF_UP);
            }
        }
    }

    private BigDecimal findPendingAmount(Connection conn, long groupId, long userId, boolean payer)
            throws SQLException {
        return findPendingAmountExcluding(conn, groupId, userId, payer, -1L);
    }

    private BigDecimal findPendingAmountExcluding(
            Connection conn, long groupId, long userId, boolean payer, long excludedSettlementId
    ) throws SQLException {
        String partyColumn = payer ? "payer_id" : "payee_id";
        String sql = "SELECT COALESCE(SUM(amount), 0.00) FROM settlements "
                + "WHERE group_id = ? AND " + partyColumn + " = ? AND status = 'PENDING' AND id <> ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            ps.setLong(3, excludedSettlementId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1).setScale(2, RoundingMode.HALF_UP);
            }
        }
    }

    private SettlementView findById(Connection conn, long settlementId) throws SQLException {
        String sql = SELECT_SETTLEMENT_VIEW + " WHERE s.id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, settlementId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new ApiException(HttpStatus.NOT_FOUND, "Settlement #" + settlementId + " not found");
                }
                return mapSettlementRow(rs);
            }
        }
    }

    private SettlementView mapSettlementRow(ResultSet rs) throws SQLException {
        Timestamp ts = rs.getTimestamp("created_at");
        Instant createdAt = ts != null ? ts.toInstant() : Instant.now();
        return new SettlementView(
                rs.getLong("id"),
                rs.getLong("group_id"),
                rs.getLong("payer_id"),
                rs.getString("payer_name"),
                rs.getLong("payee_id"),
                rs.getString("payee_name"),
                rs.getString("payee_upi_id"),
                rs.getBigDecimal("amount").setScale(2, RoundingMode.HALF_UP),
                rs.getString("utr_number"),
                rs.getString("status"),
                createdAt
        );
    }
}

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
        String insertSql = """
                INSERT INTO settlements (group_id, payer_id, payee_id, amount, utr_number, status)
                VALUES (?, ?, ?, ?, ?, 'PENDING')
                """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, groupId);
            ps.setLong(2, payerId);
            ps.setLong(3, payeeId);
            ps.setBigDecimal(4, amount);
            ps.setString(5, utrNumber);
            ps.executeUpdate();

            long settlementId;
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("Failed to retrieve generated settlement ID");
                }
                settlementId = keys.getLong(1);
            }
            return findById(conn, settlementId);
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to create settlement: " + ex.getMessage());
        }
    }

    /**
     * Atomically transitions a PENDING settlement to CONFIRMED and writes the two balanced
     * double-entry ledger rows (payer CREDIT, payee DEBIT) inside one ACID transaction.
     */
    public SettlementView confirmSettlementAtomically(long settlementId, String utrNumber) {
        return txExecutor.execute(conn -> {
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

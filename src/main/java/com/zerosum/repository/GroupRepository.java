package com.zerosum.repository;

import com.zerosum.exception.ApiException;
import com.zerosum.model.AuditLogEntry;
import com.zerosum.model.CategoryTotal;
import com.zerosum.model.MemberBalance;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Repository
public class GroupRepository {

    private final DataSource dataSource;

    public GroupRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Optional<String> findGroupName(long groupId) {
        String sql = "SELECT name FROM `groups` WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(rs.getString("name"));
                }
                return Optional.empty();
            }
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to load group: " + ex.getMessage());
        }
    }

    public boolean isGroupMember(long groupId, long userId) {
        String sql = "SELECT 1 FROM group_members WHERE group_id = ? AND user_id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to verify membership: " + ex.getMessage());
        }
    }

    public List<MemberBalance> findMemberBalances(long groupId) {
        String sql = """
                SELECT u.id, u.name, u.email, u.upi_id, gm.role,
                       COALESCE(SUM(
                           CASE
                               WHEN (e.group_id = ? OR s.group_id = ?) AND l.entry_type = 'CREDIT' THEN l.amount
                               WHEN (e.group_id = ? OR s.group_id = ?) AND l.entry_type = 'DEBIT'  THEN -l.amount
                               ELSE 0.00
                           END
                       ), 0.00) AS net_balance
                FROM group_members gm
                JOIN users u ON gm.user_id = u.id
                LEFT JOIN ledger_entries l ON l.user_id = u.id
                LEFT JOIN expenses e ON l.expense_id = e.id
                LEFT JOIN settlements s ON l.settlement_id = s.id
                WHERE gm.group_id = ?
                GROUP BY u.id, u.name, u.email, u.upi_id, gm.role
                ORDER BY u.id ASC
                """;
        List<MemberBalance> members = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, groupId);
            ps.setLong(3, groupId);
            ps.setLong(4, groupId);
            ps.setLong(5, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    members.add(new MemberBalance(
                            rs.getLong("id"),
                            rs.getString("name"),
                            rs.getString("email"),
                            rs.getString("upi_id"),
                            rs.getString("role"),
                            rs.getBigDecimal("net_balance").setScale(2, RoundingMode.HALF_UP)
                    ));
                }
            }
            return members;
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to load member balances: " + ex.getMessage());
        }
    }

    public List<CategoryTotal> findCategoryTotals(long groupId) {
        String sql = """
                SELECT category, SUM(total_amount) AS category_total
                FROM expenses
                WHERE group_id = ?
                GROUP BY category
                ORDER BY category_total DESC, category ASC
                """;
        List<String> categories = new ArrayList<>();
        List<BigDecimal> amounts = new ArrayList<>();
        BigDecimal grandTotal = BigDecimal.ZERO;

        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BigDecimal catTotal = rs.getBigDecimal("category_total").setScale(2, RoundingMode.HALF_UP);
                    categories.add(rs.getString("category"));
                    amounts.add(catTotal);
                    grandTotal = grandTotal.add(catTotal);
                }
            }
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to load category totals: " + ex.getMessage());
        }

        List<CategoryTotal> result = new ArrayList<>(categories.size());
        for (int i = 0; i < categories.size(); i++) {
            BigDecimal amt = amounts.get(i);
            double pct = grandTotal.compareTo(BigDecimal.ZERO) > 0
                    ? amt.multiply(BigDecimal.valueOf(100))
                    .divide(grandTotal, 1, RoundingMode.HALF_UP)
                    .doubleValue()
                    : 0.0;
            result.add(new CategoryTotal(categories.get(i), amt, pct));
        }
        return result;
    }

    public List<AuditLogEntry> findAuditLogsForGroup(long groupId) {
        String sql = """
                SELECT id, table_name, record_id, action_type, old_value, new_value, changed_at
                FROM audit_logs
                WHERE JSON_EXTRACT(old_value, '$.group_id') = ?
                   OR JSON_EXTRACT(new_value, '$.group_id') = ?
                ORDER BY changed_at DESC, id DESC
                LIMIT 30
                """;
        List<AuditLogEntry> logs = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, groupId);
            ps.setLong(2, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp ts = rs.getTimestamp("changed_at");
                    Instant changedAt = ts != null ? ts.toInstant() : Instant.now();
                    logs.add(new AuditLogEntry(
                            rs.getLong("id"),
                            rs.getString("table_name"),
                            rs.getLong("record_id"),
                            rs.getString("action_type"),
                            rs.getString("old_value"),
                            rs.getString("new_value"),
                            changedAt
                    ));
                }
            }
            return logs;
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to load audit logs: " + ex.getMessage());
        }
    }
}

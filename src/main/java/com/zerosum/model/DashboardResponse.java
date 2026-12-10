package com.zerosum.model;

import java.math.BigDecimal;
import java.util.List;

public record DashboardResponse(
        long groupId,
        String groupName,
        BigDecimal totalSpend,
        List<MemberBalance> members,
        List<ExpenseView> expenses,
        List<DebtEdge> rawDebts,
        List<DebtEdge> simplifiedTransfers,
        List<SettlementView> settlements,
        List<CategoryTotal> categoryTotals,
        List<AuditLogEntry> auditLogs
) {
}

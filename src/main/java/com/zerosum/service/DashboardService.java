package com.zerosum.service;

import com.zerosum.exception.ApiException;
import com.zerosum.model.AuditLogEntry;
import com.zerosum.model.CategoryTotal;
import com.zerosum.model.DashboardResponse;
import com.zerosum.model.DebtEdge;
import com.zerosum.model.ExpenseView;
import com.zerosum.model.MemberBalance;
import com.zerosum.model.SettlementView;
import com.zerosum.repository.ExpenseRepository;
import com.zerosum.repository.GroupRepository;
import com.zerosum.repository.SettlementRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
public class DashboardService {

    private final GroupRepository groupRepository;
    private final ExpenseRepository expenseRepository;
    private final SettlementRepository settlementRepository;
    private final DebtSimplifierService debtSimplifierService;

    public DashboardService(
            GroupRepository groupRepository,
            ExpenseRepository expenseRepository,
            SettlementRepository settlementRepository,
            DebtSimplifierService debtSimplifierService
    ) {
        this.groupRepository = groupRepository;
        this.expenseRepository = expenseRepository;
        this.settlementRepository = settlementRepository;
        this.debtSimplifierService = debtSimplifierService;
    }

    public DashboardResponse getDashboard(long groupId) {
        String groupName = groupRepository.findGroupName(groupId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Group #" + groupId + " not found"));

        List<MemberBalance> members = groupRepository.findMemberBalances(groupId);
        List<ExpenseView> expenses = expenseRepository.findExpensesWithSplits(groupId);
        List<SettlementView> settlements = settlementRepository.findSettlementsByGroup(groupId);
        List<CategoryTotal> categoryTotals = groupRepository.findCategoryTotals(groupId);
        List<AuditLogEntry> auditLogs = groupRepository.findAuditLogsForGroup(groupId);

        List<DebtEdge> rawDebts = debtSimplifierService.computeRawPairwiseDebts(members, expenses, settlements);
        List<DebtEdge> simplifiedTransfers = debtSimplifierService.simplify(members);

        BigDecimal totalSpend = expenses.stream()
                .map(expense -> expense.totalAmount())
                .reduce(BigDecimal.ZERO, (sum, amount) -> sum.add(amount))
                .setScale(2, RoundingMode.HALF_UP);

        return new DashboardResponse(
                groupId,
                groupName,
                totalSpend,
                members,
                expenses,
                rawDebts,
                simplifiedTransfers,
                settlements,
                categoryTotals,
                auditLogs
        );
    }
}

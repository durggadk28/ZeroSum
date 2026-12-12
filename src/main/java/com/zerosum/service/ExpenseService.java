package com.zerosum.service;

import com.zerosum.exception.ApiException;
import com.zerosum.model.CreateExpenseRequest;
import com.zerosum.model.MemberBalance;
import com.zerosum.model.UpdateExpenseRequest;
import com.zerosum.repository.ExpenseRepository;
import com.zerosum.repository.GroupRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ExpenseService {

    private static final int MAX_TITLE_LENGTH = 180;
    private static final int MAX_CATEGORY_LENGTH = 60;
    private static final BigDecimal MAX_DECIMAL_AMOUNT = new BigDecimal("9999999999.99");

    private final GroupRepository groupRepository;
    private final ExpenseRepository expenseRepository;

    public ExpenseService(GroupRepository groupRepository, ExpenseRepository expenseRepository) {
        this.groupRepository = groupRepository;
        this.expenseRepository = expenseRepository;
    }

    public long createExpense(long groupId, CreateExpenseRequest req) {
        if (req == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        groupRepository.findGroupName(groupId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Group #" + groupId + " not found"));

        String title = requireNonBlank(req.title(), "Title", MAX_TITLE_LENGTH);
        String category = requireNonBlank(req.category(), "Category", MAX_CATEGORY_LENGTH);
        if (req.paidBy() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "paidBy is required");
        }
        BigDecimal totalAmount = normalizePositiveMoney(req.totalAmount(), "totalAmount");
        List<MemberBalance> members = groupRepository.findMemberBalances(groupId);
        Set<Long> validMemberIds = members.stream()
                .map(member -> member.userId())
                .collect(Collectors.toSet());

        if (!validMemberIds.contains(req.paidBy())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Payer #" + req.paidBy() + " is not in group #" + groupId);
        }

        Map<Long, BigDecimal> debitSplits = resolveSplits(req, totalAmount, validMemberIds, members);
        return expenseRepository.createExpenseAtomically(
                groupId, req.paidBy(), title, category, totalAmount, debitSplits
        );
    }

    public void updateExpense(long expenseId, UpdateExpenseRequest req) {
        if (req == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        String title = requireNonBlank(req.title(), "Title", MAX_TITLE_LENGTH);
        String category = requireNonBlank(req.category(), "Category", MAX_CATEGORY_LENGTH);
        if (!expenseRepository.updateExpense(expenseId, title, category)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Expense #" + expenseId + " not found");
        }
    }

    public void deleteExpense(long expenseId) {
        if (!expenseRepository.deleteExpense(expenseId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Expense #" + expenseId + " not found");
        }
    }

    private Map<Long, BigDecimal> resolveSplits(
            CreateExpenseRequest req,
            BigDecimal totalAmount,
            Set<Long> validMemberIds,
            List<MemberBalance> members
    ) {
        if (req.customSplits() != null) {
            if (req.customSplits().isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Select at least one participant and enter their split amounts");
            }
            Map<Long, BigDecimal> custom = new LinkedHashMap<>();
            long sumPaise = 0;
            for (Map.Entry<Long, BigDecimal> entry : req.customSplits().entrySet()) {
                Long userId = entry.getKey();
                if (userId == null || !validMemberIds.contains(userId)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Participant #" + userId + " is not in this group");
                }
                BigDecimal scaled = normalizePositiveMoney(entry.getValue(), "Every split amount");
                custom.put(userId, scaled);
                sumPaise += DebtSimplifierService.toPaise(scaled);
            }
            long expectedPaise = DebtSimplifierService.toPaise(totalAmount);
            if (sumPaise != expectedPaise) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Custom splits must sum exactly to totalAmount (" + totalAmount + ")");
            }
            return custom;
        }

        List<Long> participants;
        if (req.participantIds() != null) {
            if (req.participantIds().isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Select at least one participant for this expense");
            }
            Set<Long> unique = new LinkedHashSet<>(req.participantIds());
            for (Long id : unique) {
                if (!validMemberIds.contains(id)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Participant #" + id + " is not in this group");
                }
            }
            participants = List.copyOf(unique);
        } else {
            participants = members.stream().map(member -> member.userId()).toList();
        }

        long totalPaise = DebtSimplifierService.toPaise(totalAmount);
        int count = participants.size();
        long basePaise = totalPaise / count;
        long remainder = totalPaise % count;
        if (basePaise == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "totalAmount is too small to split across " + count + " members");
        }

        Map<Long, BigDecimal> equalSplits = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            long sharePaise = basePaise + (i < remainder ? 1L : 0L);
            equalSplits.put(participants.get(i), DebtSimplifierService.fromPaise(sharePaise));
        }
        return equalSplits;
    }

    private BigDecimal normalizePositiveMoney(BigDecimal value, String fieldName) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " must be greater than 0");
        }
        if (value.stripTrailingZeros().scale() > 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " cannot have more than 2 decimal places");
        }
        BigDecimal scaled = value.setScale(2, RoundingMode.HALF_UP);
        if (scaled.compareTo(MAX_DECIMAL_AMOUNT) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " exceeds maximum allowed amount");
        }
        return scaled;
    }

    private String requireNonBlank(String value, String fieldName, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " is required");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    fieldName + " must be at most " + maxLength + " characters");
        }
        return trimmed;
    }
}

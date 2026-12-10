package com.zerosum.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public record CreateExpenseRequest(
        Long paidBy,
        String title,
        String category,
        BigDecimal totalAmount,
        List<Long> participantIds,
        Map<Long, BigDecimal> customSplits
) {
}

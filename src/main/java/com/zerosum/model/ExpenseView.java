package com.zerosum.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record ExpenseView(
        long id,
        long groupId,
        long paidBy,
        String paidByName,
        String title,
        String category,
        BigDecimal totalAmount,
        Instant createdAt,
        List<ExpenseSplitDetail> splits
) {
}

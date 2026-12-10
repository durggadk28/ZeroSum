package com.zerosum.model;

import java.math.BigDecimal;

public record DebtEdge(
        long fromUserId,
        String fromUserName,
        String fromUpiId,
        long toUserId,
        String toUserName,
        String toUpiId,
        BigDecimal amount
) {
}

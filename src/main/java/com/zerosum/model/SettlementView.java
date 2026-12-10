package com.zerosum.model;

import java.math.BigDecimal;
import java.time.Instant;

public record SettlementView(
        long id,
        long groupId,
        long payerId,
        String payerName,
        long payeeId,
        String payeeName,
        String payeeUpiId,
        BigDecimal amount,
        String utrNumber,
        String status,
        Instant createdAt
) {
}

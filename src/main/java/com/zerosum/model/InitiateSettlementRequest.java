package com.zerosum.model;

import java.math.BigDecimal;

public record InitiateSettlementRequest(
        Long groupId,
        Long payerId,
        Long payeeId,
        BigDecimal amount,
        String utrNumber
) {
}

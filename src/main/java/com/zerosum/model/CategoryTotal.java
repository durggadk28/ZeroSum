package com.zerosum.model;

import java.math.BigDecimal;

public record CategoryTotal(
        String category,
        BigDecimal totalAmount,
        double percentage
) {
}

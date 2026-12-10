package com.zerosum.model;

import java.math.BigDecimal;

public record ExpenseSplitDetail(
        long userId,
        String userName,
        BigDecimal shareAmount
) {
}

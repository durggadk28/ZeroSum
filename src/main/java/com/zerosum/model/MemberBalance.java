package com.zerosum.model;

import java.math.BigDecimal;

public record MemberBalance(
        long userId,
        String name,
        String email,
        String upiId,
        String role,
        BigDecimal netBalance
) {
}

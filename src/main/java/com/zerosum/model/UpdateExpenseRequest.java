package com.zerosum.model;

public record UpdateExpenseRequest(
        String title,
        String category
) {
}

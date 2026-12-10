package com.zerosum.model;

import java.time.Instant;

public record AuditLogEntry(
        long id,
        String tableName,
        long recordId,
        String actionType,
        String oldValue,
        String newValue,
        Instant changedAt
) {
}

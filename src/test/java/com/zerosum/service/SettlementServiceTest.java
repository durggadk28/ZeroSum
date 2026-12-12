package com.zerosum.service;

import com.zerosum.exception.ApiException;
import com.zerosum.repository.GroupRepository;
import com.zerosum.repository.JdbcTransactionExecutor;
import com.zerosum.repository.SettlementRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SettlementServiceTest {

    @Test
    void confirm_rejectsManualConfirmationWhenDemoModeIsDisabled() {
        SettlementService service = new SettlementService(
                new GroupRepository(null),
                new SettlementRepository(null, new JdbcTransactionExecutor(null)),
                false
        );

        ApiException ex = assertThrows(ApiException.class, () -> service.confirm(1L, null));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }
}

package com.zerosum.service;

import com.zerosum.exception.ApiException;
import com.zerosum.model.CreateExpenseRequest;
import com.zerosum.model.MemberBalance;
import com.zerosum.repository.ExpenseRepository;
import com.zerosum.repository.GroupRepository;
import com.zerosum.repository.JdbcTransactionExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExpenseServiceTest {

    private static final class StubGroupRepository extends GroupRepository {
        StubGroupRepository() {
            super(null);
        }

        @Override
        public Optional<String> findGroupName(long groupId) {
            return groupId == 1L ? Optional.of("Goa Weekend Trip") : Optional.empty();
        }

        @Override
        public List<MemberBalance> findMemberBalances(long groupId) {
            return List.of(
                    new MemberBalance(1L, "Pranav", "p@z.app", "p@okaxis", "ADMIN", BigDecimal.ZERO),
                    new MemberBalance(2L, "Durgga", "d@z.app", "d@oksbi", "MEMBER", BigDecimal.ZERO),
                    new MemberBalance(3L, "Neha", "n@z.app", "n@okicici", "MEMBER", BigDecimal.ZERO)
            );
        }
    }

    private static final class RecordingExpenseRepository extends ExpenseRepository {
        Map<Long, BigDecimal> lastSplits;
        BigDecimal lastTotal;

        RecordingExpenseRepository() {
            super(null, new JdbcTransactionExecutor(null));
        }

        @Override
        public long createExpenseAtomically(
                long groupId,
                long paidBy,
                String title,
                String category,
                BigDecimal totalAmount,
                Map<Long, BigDecimal> debitSplits
        ) {
            this.lastTotal = totalAmount;
            this.lastSplits = debitSplits;
            return 42L;
        }
    }

    @Test
    void createExpense_distributesEqualSplitRemainderInPaise() {
        RecordingExpenseRepository expenseRepo = new RecordingExpenseRepository();
        ExpenseService service = new ExpenseService(new StubGroupRepository(), expenseRepo);

        long id = service.createExpense(1L, new CreateExpenseRequest(
                1L, "Coffee", "Food", new BigDecimal("100.00"), null, null
        ));

        assertEquals(42L, id);
        assertEquals(new BigDecimal("100.00"), expenseRepo.lastTotal);
        assertEquals(new BigDecimal("33.34"), expenseRepo.lastSplits.get(1L));
        assertEquals(new BigDecimal("33.33"), expenseRepo.lastSplits.get(2L));
        assertEquals(new BigDecimal("33.33"), expenseRepo.lastSplits.get(3L));
    }

    @Test
    void createExpense_rejectsSubPaiseAmounts() {
        ExpenseService service = new ExpenseService(new StubGroupRepository(), new RecordingExpenseRepository());

        ApiException ex = assertThrows(ApiException.class, () -> service.createExpense(1L,
                new CreateExpenseRequest(1L, "Tiny", "Food", new BigDecimal("0.001"), null, null)));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void createExpense_rejectsMismatchedCustomSplits() {
        ExpenseService service = new ExpenseService(new StubGroupRepository(), new RecordingExpenseRepository());

        ApiException ex = assertThrows(ApiException.class, () -> service.createExpense(1L,
                new CreateExpenseRequest(1L, "Dinner", "Food", new BigDecimal("100.00"),
                        null, Map.of(1L, new BigDecimal("60.00"), 2L, new BigDecimal("30.00")))));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void createExpense_rejectsExplicitlyEmptyParticipantSelection() {
        ExpenseService service = new ExpenseService(new StubGroupRepository(), new RecordingExpenseRepository());

        ApiException ex = assertThrows(ApiException.class, () -> service.createExpense(1L,
                new CreateExpenseRequest(1L, "Dinner", "Food", new BigDecimal("100.00"), List.of(), null)));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void createExpense_rejectsExplicitlyEmptyCustomSplits() {
        ExpenseService service = new ExpenseService(new StubGroupRepository(), new RecordingExpenseRepository());

        ApiException ex = assertThrows(ApiException.class, () -> service.createExpense(1L,
                new CreateExpenseRequest(1L, "Dinner", "Food", new BigDecimal("100.00"), null, Map.of())));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }
}

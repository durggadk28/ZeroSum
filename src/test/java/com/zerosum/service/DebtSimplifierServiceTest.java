package com.zerosum.service;

import com.zerosum.model.DebtEdge;
import com.zerosum.model.MemberBalance;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebtSimplifierServiceTest {

    private final DebtSimplifierService service = new DebtSimplifierService();

    @Test
    void simplify_reducesBalancesToAtMostNMinusOneTransfers() {
        List<MemberBalance> members = List.of(
                new MemberBalance(1L, "Pranav", "p@z.app", "p@okaxis", "ADMIN", new BigDecimal("5900.00")),
                new MemberBalance(2L, "Durgga", "d@z.app", "d@oksbi", "MEMBER", new BigDecimal("700.00")),
                new MemberBalance(3L, "Neha", "n@z.app", "n@okicici", "MEMBER", new BigDecimal("-2500.00")),
                new MemberBalance(4L, "Raunak", "r@z.app", "r@ybl", "MEMBER", new BigDecimal("-4100.00"))
        );

        List<DebtEdge> transfers = service.simplify(members);

        assertTrue(transfers.size() <= members.size() - 1);

        Map<Long, BigDecimal> netByUser = new HashMap<>();
        for (DebtEdge edge : transfers) {
            netByUser.merge(edge.fromUserId(), edge.amount().negate(), (a, b) -> a.add(b));
            netByUser.merge(edge.toUserId(), edge.amount(), (a, b) -> a.add(b));
        }
        assertEquals(new BigDecimal("5900.00"), netByUser.get(1L));
        assertEquals(new BigDecimal("700.00"), netByUser.get(2L));
        assertEquals(new BigDecimal("-2500.00"), netByUser.get(3L));
        assertEquals(new BigDecimal("-4100.00"), netByUser.get(4L));
    }

    @Test
    void simplify_returnsEmptyWhenAllSettled() {
        List<MemberBalance> members = List.of(
                new MemberBalance(1L, "Pranav", "p@z.app", "p@okaxis", "ADMIN", BigDecimal.ZERO),
                new MemberBalance(2L, "Durgga", "d@z.app", "d@oksbi", "MEMBER", new BigDecimal("0.00"))
        );

        assertTrue(service.simplify(members).isEmpty());
    }

    @Test
    void computeRawPairwiseDebts_returnsEmptyWhenAllSettled() {
        List<MemberBalance> members = List.of(
                new MemberBalance(1L, "Pranav", "p@z.app", "p@okaxis", "ADMIN", BigDecimal.ZERO),
                new MemberBalance(2L, "Durgga", "d@z.app", "d@oksbi", "MEMBER", BigDecimal.ZERO)
        );

        assertTrue(service.computeRawPairwiseDebts(members, List.of(), List.of()).isEmpty());
    }
}

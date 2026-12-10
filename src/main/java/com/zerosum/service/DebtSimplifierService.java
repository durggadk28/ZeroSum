package com.zerosum.service;

import com.zerosum.model.DebtEdge;
import com.zerosum.model.ExpenseSplitDetail;
import com.zerosum.model.ExpenseView;
import com.zerosum.model.MemberBalance;
import com.zerosum.model.SettlementView;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

@Service
public class DebtSimplifierService {

    private static final class HeapNode {
        final MemberBalance member;
        long amountPaise;

        HeapNode(MemberBalance member, long amountPaise) {
            this.member = member;
            this.amountPaise = amountPaise;
        }
    }

    private record PairKey(long fromUserId, long toUserId) {
    }

    /**
     * Min-Cash-Flow debt simplification using two max-heaps (PriorityQueues):
     * one for net creditors (+balance) and one for net debtors (-balance).
     * Reduces N participants' balances into at most N-1 optimal transfers.
     */
    public List<DebtEdge> simplify(List<MemberBalance> members) {
        Comparator<HeapNode> maxHeapOrder = Comparator
                .comparingLong((HeapNode n) -> n.amountPaise).reversed()
                .thenComparingLong(n -> n.member.userId());

        PriorityQueue<HeapNode> creditors = new PriorityQueue<>(maxHeapOrder);
        PriorityQueue<HeapNode> debtors = new PriorityQueue<>(maxHeapOrder);

        for (MemberBalance member : members) {
            long netPaise = toPaise(member.netBalance());
            if (netPaise > 0) {
                creditors.offer(new HeapNode(member, netPaise));
            } else if (netPaise < 0) {
                debtors.offer(new HeapNode(member, -netPaise));
            }
        }

        List<DebtEdge> transfers = new ArrayList<>();
        while (!creditors.isEmpty() && !debtors.isEmpty()) {
            HeapNode topCreditor = creditors.poll();
            HeapNode topDebtor = debtors.poll();

            long settledPaise = Math.min(topCreditor.amountPaise, topDebtor.amountPaise);
            transfers.add(new DebtEdge(
                    topDebtor.member.userId(),
                    topDebtor.member.name(),
                    topDebtor.member.upiId(),
                    topCreditor.member.userId(),
                    topCreditor.member.name(),
                    topCreditor.member.upiId(),
                    fromPaise(settledPaise)
            ));

            topCreditor.amountPaise -= settledPaise;
            topDebtor.amountPaise -= settledPaise;

            if (topCreditor.amountPaise > 0) {
                creditors.offer(topCreditor);
            }
            if (topDebtor.amountPaise > 0) {
                debtors.offer(topDebtor);
            }
        }
        return transfers;
    }

    /**
     * Builds the unsimplified pairwise debt graph directly from expense splits
     * (without canceling A->B vs B->A cycles or transitive chains) for the Before/After comparison.
     */
    public List<DebtEdge> computeRawPairwiseDebts(
            List<MemberBalance> members,
            List<ExpenseView> expenses,
            List<SettlementView> settlements
    ) {
        boolean allSettled = members.stream()
                .allMatch(m -> toPaise(m.netBalance()) == 0);
        if (allSettled) {
            return List.of();
        }

        Map<Long, MemberBalance> memberById = new LinkedHashMap<>();
        for (MemberBalance m : members) {
            memberById.put(m.userId(), m);
        }

        Map<PairKey, Long> pairPaise = new LinkedHashMap<>();
        for (ExpenseView expense : expenses) {
            long creditorId = expense.paidBy();
            for (ExpenseSplitDetail split : expense.splits()) {
                if (split.userId() == creditorId) {
                    continue;
                }
                PairKey key = new PairKey(split.userId(), creditorId);
                pairPaise.merge(key, toPaise(split.shareAmount()), (a, b) -> a + b);
            }
        }

        for (SettlementView s : settlements) {
            if (!"CONFIRMED".equalsIgnoreCase(s.status())) {
                continue;
            }
            PairKey key = new PairKey(s.payerId(), s.payeeId());
            if (pairPaise.containsKey(key)) {
                long remaining = Math.max(0L, pairPaise.get(key) - toPaise(s.amount()));
                pairPaise.put(key, remaining);
            }
        }

        List<DebtEdge> rawEdges = new ArrayList<>();
        for (Map.Entry<PairKey, Long> entry : pairPaise.entrySet()) {
            long amountPaise = entry.getValue();
            if (amountPaise <= 0) {
                continue;
            }
            MemberBalance from = memberById.get(entry.getKey().fromUserId());
            MemberBalance to = memberById.get(entry.getKey().toUserId());
            if (from == null || to == null) {
                continue;
            }
            rawEdges.add(new DebtEdge(
                    from.userId(), from.name(), from.upiId(),
                    to.userId(), to.name(), to.upiId(),
                    fromPaise(amountPaise)
            ));
        }
        return rawEdges;
    }

    public static long toPaise(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2)
                .longValueExact();
    }

    public static BigDecimal fromPaise(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }
}

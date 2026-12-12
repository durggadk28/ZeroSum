package com.zerosum.service;

import com.zerosum.exception.ApiException;
import com.zerosum.model.ConfirmSettlementRequest;
import com.zerosum.model.InitiateSettlementRequest;
import com.zerosum.model.MemberBalance;
import com.zerosum.model.SettlementView;
import com.zerosum.repository.GroupRepository;
import com.zerosum.repository.SettlementRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class SettlementService {

    private static final int MAX_UTR_LENGTH = 64;
    private static final BigDecimal MAX_DECIMAL_AMOUNT = new BigDecimal("9999999999.99");

    private final GroupRepository groupRepository;
    private final SettlementRepository settlementRepository;
    private final boolean demoConfirmationsEnabled;

    public SettlementService(
            GroupRepository groupRepository,
            SettlementRepository settlementRepository,
            @Value("${zerosum.demo-confirmations-enabled:true}") boolean demoConfirmationsEnabled
    ) {
        this.groupRepository = groupRepository;
        this.settlementRepository = settlementRepository;
        this.demoConfirmationsEnabled = demoConfirmationsEnabled;
    }

    public SettlementView initiate(InitiateSettlementRequest req) {
        if (req == null || req.groupId() == null || req.payerId() == null || req.payeeId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "groupId, payerId, and payeeId are required");
        }
        if (req.payerId().equals(req.payeeId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Payer and payee must be different users");
        }
        if (req.amount() == null || req.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Settlement amount must be greater than 0");
        }
        if (req.amount().stripTrailingZeros().scale() > 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Settlement amount cannot have more than 2 decimal places");
        }

        groupRepository.findGroupName(req.groupId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Group #" + req.groupId() + " not found"));

        if (!groupRepository.isGroupMember(req.groupId(), req.payerId())
                || !groupRepository.isGroupMember(req.groupId(), req.payeeId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Both payer and payee must belong to group #" + req.groupId());
        }

        if (settlementRepository.hasPendingSettlementBetween(req.groupId(), req.payerId(), req.payeeId())) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "A pending settlement already exists between payer #" + req.payerId() + " and payee #" + req.payeeId());
        }

        BigDecimal amount = req.amount().setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(MAX_DECIMAL_AMOUNT) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Settlement amount exceeds maximum allowed amount");
        }

        MemberBalance payer = null;
        MemberBalance payee = null;
        for (MemberBalance m : groupRepository.findMemberBalances(req.groupId())) {
            if (m.userId() == req.payerId()) {
                payer = m;
            } else if (m.userId() == req.payeeId()) {
                payee = m;
            }
        }
        if (payer != null && payer.netBalance().compareTo(BigDecimal.ZERO) >= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Payer #" + req.payerId() + " does not owe any balance");
        }
        if (payer != null && amount.compareTo(payer.netBalance().abs()) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Settlement amount (" + amount + ") exceeds payer's owed balance (" + payer.netBalance().abs() + ")");
        }
        if (payee != null && payee.netBalance().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Payee #" + req.payeeId() + " is not owed any balance");
        }
        String utr = normalizeOptional(req.utrNumber());
        return settlementRepository.createPendingSettlement(
                req.groupId(), req.payerId(), req.payeeId(), amount, utr
        );
    }

    public SettlementView confirm(long settlementId, ConfirmSettlementRequest req) {
        if (!demoConfirmationsEnabled) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Manual settlement confirmation is disabled; this application has no payment verification integration");
        }
        String utr = req != null ? normalizeOptional(req.utrNumber()) : null;
        return settlementRepository.confirmSettlementAtomically(settlementId, utr);
    }

    private String normalizeOptional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > MAX_UTR_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "utrNumber must be at most " + MAX_UTR_LENGTH + " characters");
        }
        return trimmed;
    }
}

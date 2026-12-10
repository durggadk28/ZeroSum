package com.zerosum.controller;

import com.zerosum.model.ConfirmSettlementRequest;
import com.zerosum.model.InitiateSettlementRequest;
import com.zerosum.model.SettlementView;
import com.zerosum.service.SettlementService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settlements")
public class SettlementController {

    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = settlementService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SettlementView initiateSettlement(@RequestBody InitiateSettlementRequest request) {
        return settlementService.initiate(request);
    }

    @PostMapping("/{settlementId}/confirm")
    public SettlementView confirmSettlement(
            @PathVariable("settlementId") long settlementId,
            @RequestBody(required = false) ConfirmSettlementRequest request
    ) {
        return settlementService.confirm(settlementId, request);
    }
}

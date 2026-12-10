package com.zerosum.controller;

import com.zerosum.model.CreateExpenseRequest;
import com.zerosum.model.UpdateExpenseRequest;
import com.zerosum.service.ExpenseService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class ExpenseController {

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @PostMapping("/api/groups/{groupId}/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> createExpense(
            @PathVariable("groupId") long groupId,
            @RequestBody CreateExpenseRequest request
    ) {
        long id = expenseService.createExpense(groupId, request);
        return Map.of("id", id);
    }

    @PutMapping("/api/expenses/{expenseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateExpense(
            @PathVariable("expenseId") long expenseId,
            @RequestBody UpdateExpenseRequest request
    ) {
        expenseService.updateExpense(expenseId, request);
    }

    @DeleteMapping("/api/expenses/{expenseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteExpense(@PathVariable("expenseId") long expenseId) {
        expenseService.deleteExpense(expenseId);
    }
}

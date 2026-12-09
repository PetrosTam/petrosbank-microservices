package com.backendev.transactionservice.controller;

import com.backendev.transactionservice.dto.AccountBalanceInfo;
import com.backendev.transactionservice.dto.TransactionInfo;
import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.dto.TransactionResponse;
import com.backendev.transactionservice.dto.TransferRequest;
import com.backendev.transactionservice.service.TransactionService;
import com.backendev.transactionservice.service.IdempotentTransactionService;
import com.backendev.transactionservice.service.IdempotencyKey;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Slf4j
@RequestMapping("/api/v1/transactions")
public class TransactionController {

    private final TransactionService transactionService;

    private final IdempotentTransactionService idempotentTransactions;

    public TransactionController(TransactionService transactionService, IdempotentTransactionService idempotentTransactions) {
        this.transactionService = transactionService;
        this.idempotentTransactions = idempotentTransactions;
    }

    private String key(HttpServletRequest request) {
        return IdempotencyKey.requireSingle(Collections.list(request.getHeaders("Idempotency-Key")));
    }

    @PostMapping("/deposit")
    @io.swagger.v3.oas.annotations.Operation(parameters = @Parameter(name = "Idempotency-Key",
            in = io.swagger.v3.oas.annotations.enums.ParameterIn.HEADER, required = true,
            description = "Unique client-generated key per monetary operation; reuse only for retries"))
    public ResponseEntity<TransactionResponse> depositMoney(@Valid @RequestBody TransactionRequest request, HttpServletRequest http) {
        TransactionResponse response = idempotentTransactions.deposit(key(http), request);
        return new ResponseEntity<>(response,HttpStatus.CREATED);
    }

    @PostMapping("/withdraw")
    @io.swagger.v3.oas.annotations.Operation(parameters = @Parameter(name = "Idempotency-Key",
            in = io.swagger.v3.oas.annotations.enums.ParameterIn.HEADER, required = true,
            description = "Unique client-generated key per monetary operation; reuse only for retries"))
    public ResponseEntity<TransactionResponse> withdrawMoney(@Valid @RequestBody TransactionRequest request, HttpServletRequest http) {
        TransactionResponse response = idempotentTransactions.withdraw(key(http), request);
        return new ResponseEntity<>(response,HttpStatus.CREATED);
    }

    @PostMapping("/transfer")
    @io.swagger.v3.oas.annotations.Operation(parameters = @Parameter(name = "Idempotency-Key",
            in = io.swagger.v3.oas.annotations.enums.ParameterIn.HEADER, required = true,
            description = "Unique client-generated key per monetary operation; reuse only for retries"))
    public ResponseEntity<TransactionResponse> transferMoney(@Valid @RequestBody TransferRequest request, HttpServletRequest http) {
        TransactionResponse response = idempotentTransactions.transfer(key(http), request);
        return new ResponseEntity<>(response,HttpStatus.CREATED);
    }

    @GetMapping("/account/{accountNumber}")
    public ResponseEntity<List<TransactionInfo>> fetchTransactionsByAccount(@PathVariable @NotNull Long accountNumber){
        List<TransactionInfo> transactionInfo = transactionService.fetchTransactionsByAccount(accountNumber);
        return new ResponseEntity<>(transactionInfo,HttpStatus.OK);
    }

    @GetMapping("/balance/{accountNumber}")
    public ResponseEntity<AccountBalanceInfo> fetchAccountBalance(@PathVariable @NotNull Long accountNumber){
        AccountBalanceInfo accountBalance = transactionService.fetchAccountBalance(accountNumber);
        return new ResponseEntity<>(accountBalance, HttpStatus.OK);
    }
}

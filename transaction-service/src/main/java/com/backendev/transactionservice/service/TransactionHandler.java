package com.backendev.transactionservice.service;

import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.dto.TransactionResponse;
import com.backendev.transactionservice.dto.TransferRequest;
import com.backendev.transactionservice.entity.Transaction;
import com.backendev.transactionservice.enums.TransactionType;
import com.backendev.transactionservice.exception.InsufficientFundsException;
import com.backendev.transactionservice.exception.InvalidAccountException;
import com.backendev.transactionservice.exception.InvalidTransactionRequestException;
import com.backendev.transactionservice.exception.TransactionProcessingException;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Component
@Slf4j
@AllArgsConstructor
public class TransactionHandler {

    private final SecurityService securityService;
    private final TransactionProcessor transactionProcessor;
    private final AccountService accountService;
    private final BalanceManager balanceManager;
    private final BalanceProjection balanceProjection;

    @Transactional(rollbackFor = Exception.class)
    public TransactionResponse processTransaction(TransactionRequest request,
                                                   TransactionType type,
                                                   BalanceOperation operation) {
        Money.requireAmount(request.getAmount());
        if (request.getAccountNumber() == null || request.getAccountNumber() <= 0) {
            throw new InvalidTransactionRequestException("Account number must be positive");
        }
        String currentUserId = securityService.getCurrentUserId();
        accountService.validateAccountAndOwnership(request.getAccountNumber(), currentUserId);

        balanceManager.lockAccounts(request.getAccountNumber());
        Transaction transaction = transactionProcessor.createAndSaveTransaction(request, type);

        BigDecimal newBalance = operation.processBalanceChange();
        TransactionResponse response = transactionProcessor.completeTransaction(transaction, newBalance);

        balanceProjection.schedule(request.getAccountNumber());

        return response;
    }

    @Transactional(rollbackFor = Exception.class)
    public TransactionResponse processTransferTransaction(TransferRequest request) {
        Money.requireAmount(request.getAmount());
        if (request.getFromAccountNumber() == null || request.getToAccountNumber() == null
                || request.getFromAccountNumber() <= 0 || request.getToAccountNumber() <= 0
                || request.getFromAccountNumber().equals(request.getToAccountNumber())) {
            throw new InvalidTransactionRequestException("Transfer requires distinct accounts");
        }
        balanceManager.lockAccounts(request.getFromAccountNumber(), request.getToAccountNumber());
        Transaction transaction = transactionProcessor.createAndSaveTransaction(request, TransactionType.TRANSFER);

        balanceManager.validateSufficientFunds(request.getFromAccountNumber(), request.getAmount());
        balanceManager.updateAccountBalance(request.getFromAccountNumber(), request.getAmount().negate());
        balanceManager.updateAccountBalance(request.getToAccountNumber(), request.getAmount());

        BigDecimal fromBalance = balanceManager.getBalance(request.getFromAccountNumber());

        TransactionResponse response = transactionProcessor.completeTransaction(transaction, fromBalance);

        balanceProjection.schedule(request.getFromAccountNumber());
        balanceProjection.schedule(request.getToAccountNumber());

        return response;
    }

    @FunctionalInterface
    public interface BalanceOperation {
        BigDecimal processBalanceChange() throws InsufficientFundsException, InvalidAccountException, TransactionProcessingException;
    }
}

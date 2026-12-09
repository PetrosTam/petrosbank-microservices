package com.backendev.transactionservice.service;

import com.backendev.transactionservice.entity.AccountBalance;
import com.backendev.transactionservice.exception.InsufficientFundsException;
import com.backendev.transactionservice.exception.InvalidTransactionRequestException;
import com.backendev.transactionservice.repository.AccountBalanceRepository;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

@Component
@Slf4j
@AllArgsConstructor
public class BalanceManager {

    private final AccountBalanceRepository accountBalanceRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAccounts(Long... numbers) {
        Arrays.stream(numbers).distinct().sorted().forEach(this::lockBalance);
    }

    private AccountBalance lockBalance(Long number) {
        if (number == null || number <= 0) {
            throw new InvalidTransactionRequestException("Account number must be positive");
        }
        accountBalanceRepository.insertIfMissing(number);
        return accountBalanceRepository.findForUpdate(number).orElseThrow();
    }

    @Transactional
    public void updateAccountBalance(Long accountNumber, BigDecimal amount) {
        Money.requireAmount(amount == null ? null : amount.abs());
        AccountBalance accountBalance = lockBalance(accountNumber);
        BigDecimal next = accountBalance.getBalance().add(amount);
        if (next.signum() < 0) {
            throw new InsufficientFundsException("Insufficient balance. Required: " + amount.abs()
                    + ", Available: " + accountBalance.getBalance());
        }
        if (!Money.fits(next)) {
            throw new InvalidTransactionRequestException("Resulting balance exceeds monetary precision");
        }
        accountBalance.setBalance(next);
        accountBalance.setLastUpdated(Instant.now());

        accountBalanceRepository.save(accountBalance);
    }

    @Transactional(readOnly = true)
    public void validateSufficientFunds(Long accountNumber, BigDecimal amount) {
        BigDecimal currentBalance = getBalance(accountNumber);
        if (currentBalance.compareTo(amount) < 0) {
            log.warn("Insufficient funds for account {}: required={}, available={}",
                    accountNumber, amount, currentBalance);
            throw new InsufficientFundsException("Insufficient balance. Required: " + amount + ", Available: " + currentBalance);
        }
    }

    public BigDecimal getBalance(Long accountNumber) {
        return accountBalanceRepository.findById(accountNumber)
                .map(AccountBalance::getBalance)
                .orElse(BigDecimal.ZERO);
    }
}

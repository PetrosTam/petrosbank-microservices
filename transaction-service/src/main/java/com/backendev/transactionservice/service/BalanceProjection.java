package com.backendev.transactionservice.service;

import com.backendev.transactionservice.repository.AccountBalanceRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Best-effort mirror update; the transaction database remains authoritative. */
@Component
@Slf4j
public class BalanceProjection {
    private final AccountBalanceRepository balances;
    private final TransactionProcessor processor;
    private final TransactionTemplate projectionTransaction;

    public BalanceProjection(AccountBalanceRepository balances, TransactionProcessor processor,
                             PlatformTransactionManager transactionManager) {
        this.balances = balances;
        this.processor = processor;
        this.projectionTransaction = new TransactionTemplate(transactionManager);
        this.projectionTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void schedule(Long number) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Balance projection requires a transaction");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    // Read the latest committed balance, not a possibly stale response snapshot.
                    // Serialize successful mirror writes for this account, even across instances.
                    projectionTransaction.executeWithoutResult(status -> {
                        var balance = balances.findForUpdate(number).orElseThrow().getBalance();
                        processor.syncBalanceToAccountService(number, balance);
                    });
                } catch (RuntimeException exception) {
                    // The money transaction has already committed. Never report it as rolled back.
                    log.error("Post-commit balance projection failed for account {} ({})", number,
                            exception.getClass().getSimpleName());
                }
            }
        });
    }
}

package com.backendev.transactionservice.integration.repository;

import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.entity.AccountBalance;
import com.backendev.transactionservice.exception.InvalidAccountException;
import com.backendev.transactionservice.repository.AccountBalanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
class AccountBalanceRepositoryIT extends PostgresIntegrationSupport {

    @Autowired
    private AccountBalanceRepository repository;

    private static final Long ACC_NUM_1 = 1234567890L;
    private static final Long ACC_NUM_2 = 9876543210L;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
    }

    @Test
    void testSaveAndFindById() {
        AccountBalance balance = new AccountBalance(ACC_NUM_1, BigDecimal.valueOf(5000), Instant.now());
        repository.save(balance);

        Optional<AccountBalance> accountBalance = repository.findById(ACC_NUM_1);
        assertTrue(accountBalance.isPresent());
        assertEquals(0, BigDecimal.valueOf(5000).compareTo(accountBalance.orElseThrow().getBalance()));
    }

    @Test
    void testFindByAccountNumber() {
        repository.save(new AccountBalance(ACC_NUM_1, BigDecimal.valueOf(3000), Instant.now()));

        Optional<AccountBalance> accountBalance = repository.findByAccountNumber(ACC_NUM_1);
        assertTrue(accountBalance.isPresent());
        assertEquals(0, BigDecimal.valueOf(3000).compareTo(accountBalance.orElseThrow().getBalance()));
    }

    @Test
    void testUpdateBalance() {
        repository.save(new AccountBalance(ACC_NUM_1, BigDecimal.valueOf(1000), Instant.now()));

        AccountBalance balance = repository.findById(ACC_NUM_1).orElseThrow(() -> new InvalidAccountException("Account not found "+ ACC_NUM_1));
        balance.setBalance(BigDecimal.valueOf(2000));
        repository.save(balance);

        assertEquals(0, BigDecimal.valueOf(2000).compareTo(repository.findById(ACC_NUM_1).orElseThrow().getBalance()));
    }

    @Test
    void testFindByIdNotFound() {
        assertTrue(repository.findById(ACC_NUM_1).isEmpty());
    }

    @Test
    void testDeleteById() {
        repository.save(new AccountBalance(ACC_NUM_1, BigDecimal.valueOf(5000), Instant.now()));
        repository.deleteById(ACC_NUM_1);

        assertTrue(repository.findById(ACC_NUM_1).isEmpty());
    }

    @Test
    void testMultipleAccounts() {
        repository.save(new AccountBalance(ACC_NUM_1, BigDecimal.valueOf(1000), Instant.now()));
        repository.save(new AccountBalance(ACC_NUM_2, BigDecimal.valueOf(5000), Instant.now()));

        assertEquals(2, repository.count());
        assertEquals(0, BigDecimal.valueOf(1000).compareTo(repository.findById(ACC_NUM_1).orElseThrow().getBalance()));
        assertEquals(0, BigDecimal.valueOf(5000).compareTo(repository.findById(ACC_NUM_2).orElseThrow().getBalance()));
    }
}

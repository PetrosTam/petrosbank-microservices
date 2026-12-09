package com.backendev.accountservice.integration.service;

import com.backendev.accountservice.dto.CreateAccountRequest;
import com.backendev.accountservice.dto.UpdateAccountBalanceRequest;
import com.backendev.accountservice.enums.AccountStatus;
import com.backendev.accountservice.enums.AccountType;
import com.backendev.accountservice.exception.BalanceProjectionConflictException;
import com.backendev.accountservice.integration.PostgresIntegrationSupport;
import com.backendev.accountservice.messaging.AccountEventPublisher;
import com.backendev.accountservice.repository.AccountRepository;
import com.backendev.accountservice.service.AccountService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

/** No enclosing test transaction: exercise real competing receiver transactions. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class BalanceProjectionReceiverIT extends PostgresIntegrationSupport {
    @Autowired private AccountService accounts;
    @Autowired private AccountRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @MockitoBean private AccountEventPublisher publisher;
    private long number;

    @BeforeEach void setup() {
        repository.deleteAll();
        var request = new CreateAccountRequest();
        request.setAccountType(AccountType.SAVINGS);
        request.setAccountName("projection-test");
        number = accounts.createAccount("123", "projection@example.invalid", request).getAccountNumber();
    }

    @Test void newerVersionWinsAndReplayOrOlderVersionDoesNotChangeBalance() {
        apply(2, "25.50"); apply(1, "999.00"); apply(2, "25.5");
        assertState(2, "25.50");
    }

    @Test void sameVersionWithDifferentBalanceIsRejectedAndDoesNotMutate() {
        apply(1, "25.50");
        assertThatThrownBy(() -> apply(1, "99.00")).isInstanceOf(BalanceProjectionConflictException.class);
        assertState(1, "25.50");
    }

    @Test void frozenAccountStillReceivesAlreadyCommittedMoneyProjection() {
        accounts.markAccountFrozen(number);
        apply(1, "25.50");
        assertState(1, "25.50");
        assertThat(repository.findByAccountNumber(number).orElseThrow().getStatus()).isEqualTo(AccountStatus.FROZEN);
    }

    @Test void competingReceiverTransactionsConvergeToHighestVersion() throws Exception {
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var older = pool.submit(() -> { ready.countDown(); if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); apply(1,"10.00"); return true; });
            var newer = pool.submit(() -> { ready.countDown(); if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); apply(2,"20.00"); return true; });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(older.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(newer.get(15, TimeUnit.SECONDS)).isTrue();
            assertState(2,"20.00");
        } finally { go.countDown(); pool.shutdownNow(); assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue(); }
    }

    @Test void postgresV1UpgradePreservesExistingBalanceAndInitializesVersionZero() {
        String schema = "account_projection_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema).target("1")
                    .baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".account (account_number,user_id,balance,created_at,updated_at) VALUES (1,'legacy',25.50,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
            var flyway = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).cleanDisabled(true).load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(jdbc.queryForObject("SELECT balance FROM " + schema + ".account", BigDecimal.class)).isEqualByComparingTo("25.50");
            assertThat(jdbc.queryForObject("SELECT balance_projection_version FROM " + schema + ".account", Long.class)).isZero();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        } finally { jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
    }

    private void apply(long version, String amount) { accounts.updateAccountBalance(new UpdateAccountBalanceRequest(number, new BigDecimal(amount), version)); }
    private void assertState(long version, String amount) {
        var account = repository.findByAccountNumber(number).orElseThrow();
        assertThat(account.getBalanceProjectionVersion()).isEqualTo(version);
        assertThat(account.getBalance()).isEqualByComparingTo(amount);
    }
}

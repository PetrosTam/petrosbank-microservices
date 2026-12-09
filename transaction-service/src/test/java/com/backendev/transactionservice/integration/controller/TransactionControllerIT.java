package com.backendev.transactionservice.integration.controller;

import com.backendev.transactionservice.integration.PostgresIntegrationSupport;
import com.backendev.transactionservice.messaging.TransactionEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.backendev.transactionservice.dto.TransactionRequest;
import com.backendev.transactionservice.dto.TransferRequest;
import com.backendev.transactionservice.integration.config.TestFeignConfig;
import com.backendev.transactionservice.client.AccountServiceClient;
import com.backendev.transactionservice.repository.AccountBalanceRepository;
import com.backendev.transactionservice.repository.TransactionRepository;
import com.backendev.transactionservice.service.BalanceManager;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TransactionControllerIT extends PostgresIntegrationSupport {

    @MockitoBean
    private TransactionEventPublisher isolatedEventPublisher;

    @MockitoBean
    private AccountServiceClient accountServiceClient;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper objectMapper;

    @Autowired
    private BalanceManager balanceManager;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private AccountBalanceRepository accountBalanceRepository;

    private static final Long ACCOUNT_NUMBER = 123456L;
    private static final Long TO_ACCOUNT_NUMBER = 654321L;
    private static final BigDecimal AMOUNT = new BigDecimal("100.00");
    private static final String DESCRIPTION = "Test transaction";

    @BeforeEach
    void setUp() {
        TestFeignConfig.stubAccountService(accountServiceClient, ACCOUNT_NUMBER, TO_ACCOUNT_NUMBER, "123");
        transactionRepository.deleteAll();
        accountBalanceRepository.deleteAll();
    }

    @Test
    void anotherCustomersBalanceCannotBeRead() throws Exception {
        balanceManager.updateAccountBalance(TO_ACCOUNT_NUMBER, BigDecimal.TEN);
        mockMvc.perform(get("/api/v1/transactions/balance/{accountNumber}", TO_ACCOUNT_NUMBER).with(authenticated()))
                .andExpect(status().isForbidden());
    }

    @Test
    void anotherCustomersHistoryCannotBeRead() throws Exception {
        balanceManager.updateAccountBalance(TO_ACCOUNT_NUMBER, BigDecimal.TEN);
        mockMvc.perform(get("/api/v1/transactions/account/{accountNumber}", TO_ACCOUNT_NUMBER).with(authenticated()))
                .andExpect(status().isForbidden());
    }

    @Test
    void fractionalCentRejectedWithoutWritingMoney() throws Exception {
        var request = new TransactionRequest(ACCOUNT_NUMBER, new BigDecimal("1.001"), DESCRIPTION);
        mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
        org.junit.jupiter.api.Assertions.assertEquals(0, transactionRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(0, accountBalanceRepository.count());
    }

    @Test
    void oversizedAmountRejectedWithoutWritingMoney() throws Exception {
        var request = new TransactionRequest(ACCOUNT_NUMBER, BigDecimal.TEN.pow(36), DESCRIPTION);
        mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
        org.junit.jupiter.api.Assertions.assertEquals(0, transactionRepository.count());
    }

    @Nested
    class DepositMoney{

        @Test
        void depositMoney_WithValidRequest_ReturnsCreatedStatus() throws Exception {
           TransactionRequest request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.type").value("DEPOSIT"))
                    .andExpect(jsonPath("$.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.amount").value(100.00));
        }

        @Test
        void depositMoney_WithNullAccountNumber_ReturnsBadRequest() throws Exception {
           TransactionRequest request = new TransactionRequest(null, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void depositMoney_WithInvalidAmount_ReturnsBadRequest() throws Exception {
           TransactionRequest request = new TransactionRequest(ACCOUNT_NUMBER, new BigDecimal("0.00"), DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void depositMoney_WithNullDescription_ReturnsBadRequest() throws Exception {
           TransactionRequest request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, null);

            mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    class WithdrawMoney{

        @Test
        void withdrawMoney_WithValidRequest_ReturnsCreatedStatus() throws Exception {
            balanceManager.updateAccountBalance(ACCOUNT_NUMBER, new BigDecimal("500.00"));
            TransactionRequest request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/withdraw").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.type").value("WITHDRAWAL"))
                    .andExpect(jsonPath("$.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.accountBalance").value(400.00));
        }

        @Test
        void withdrawMoney_WithInsufficientFunds_Returns409Conflict() throws Exception {
            TransactionRequest request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/withdraw").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.errorCode").value("CONFLICT"));
        }
    }

    @Nested
    class TransferMoney{

        @Test
        void transferMoney_WithValidRequest_ReturnsCreatedStatus() throws Exception {
            balanceManager.updateAccountBalance(ACCOUNT_NUMBER, new BigDecimal("500.00"));
            TransferRequest request = new TransferRequest(ACCOUNT_NUMBER, TO_ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/transfer").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.type").value("TRANSFER"))
                    .andExpect(jsonPath("$.fromAccountNumber").value(ACCOUNT_NUMBER))
                    .andExpect(jsonPath("$.toAccountNumber").value(TO_ACCOUNT_NUMBER))
                    .andExpect(jsonPath("$.status").value("COMPLETED"));
        }

        @Test
        void transferMoney_WithNullToAccount_ReturnsBadRequest() throws Exception {
           TransferRequest request = new TransferRequest(ACCOUNT_NUMBER, null, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/transfer").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void transferMoney_WithNullFromAccount_ReturnsBadRequest() throws Exception {
           TransferRequest request = new TransferRequest(null, TO_ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/transfer").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void transferMoney_WithInsufficientFunds_Returns409Conflict() throws Exception {
            // Arrange - No balance available
            TransferRequest request = new TransferRequest(ACCOUNT_NUMBER, TO_ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);

            mockMvc.perform(post("/api/v1/transactions/transfer").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isConflict());
        }
    }
    

    @Nested
    class FetchTransactions{

        @Test
        void fetchTransactionsByAccount_WithValidAccount_ReturnsOkStatus() throws Exception {
            // Arrange - Create a transaction
            balanceManager.updateAccountBalance(ACCOUNT_NUMBER, AMOUNT);

            TransactionRequest request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
            mockMvc.perform(post("/api/v1/transactions/deposit").header("Idempotency-Key", java.util.UUID.randomUUID().toString()).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated());

            mockMvc.perform(get("/api/v1/transactions/account/{accountNumber}", ACCOUNT_NUMBER).with(authenticated()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(greaterThan(0))))
                    .andExpect(jsonPath("$[0].type").value("DEPOSIT"));
        }

        @Test
        void fetchTransactionsByAccount_WithInvalidAccount_Returns404NotFound() throws Exception {
            mockMvc.perform(get("/api/v1/transactions/account/{accountNumber}", 999999L).with(authenticated()))
                    .andExpect(status().isNotFound());
        }
    }
    

    @Nested
    class FetchAccountBalance{

        @Test
        void fetchAccountBalance_WithValidAccount_ReturnsOkStatus() throws Exception {
            balanceManager.updateAccountBalance(ACCOUNT_NUMBER, new BigDecimal("5000.00"));

            mockMvc.perform(get("/api/v1/transactions/balance/{accountNumber}", ACCOUNT_NUMBER).with(authenticated()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accountNumber").value(ACCOUNT_NUMBER))
                    .andExpect(jsonPath("$.balance").value(5000.00));
        }

        @Test
        void fetchAccountBalance_WithInvalidAccount_Returns404NotFound() throws Exception {
            mockMvc.perform(get("/api/v1/transactions/balance/{accountNumber}", 999999L).with(authenticated()))
                    .andExpect(status().isNotFound());
        }
    }
    

    @Test
    void monetaryEndpointsRequireExactlyOneIdempotencyKey() throws Exception {
        var single = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
        var transfer = new TransferRequest(ACCOUNT_NUMBER, TO_ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
        for (String operation : java.util.List.of("deposit", "withdraw", "transfer")) {
            String body = objectMapper.writeValueAsString(operation.equals("transfer") ? transfer : single);
            mockMvc.perform(post("/api/v1/transactions/" + operation).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(post("/api/v1/transactions/" + operation).with(authenticated())
                            .header("Idempotency-Key", "one", "two")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        org.junit.jupiter.api.Assertions.assertEquals(0, transactionRepository.count());
    }

    @Test
    void invalidIdempotencyKeysDoNotWriteMoney() throws Exception {
        var request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
        for (String key : java.util.List.of("", " ", "contains space", "comma,separated", "x".repeat(129))) {
            mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated())
                            .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }
        org.junit.jupiter.api.Assertions.assertEquals(0, transactionRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(0, accountBalanceRepository.count());
    }

    @Test
    void repeatedDepositReturnsSameHttpResponseAndOneRecord() throws Exception {
        var request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
        String body = objectMapper.writeValueAsString(request);
        String first = mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated())
                        .header("Idempotency-Key", "repeat-http").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String replay = mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated())
                        .header("Idempotency-Key", "repeat-http").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertEquals(first, replay);
        org.junit.jupiter.api.Assertions.assertEquals(1, transactionRepository.count());
    }

    @Test
    void conflictingKeyReturns409AndNoAdditionalMutation() throws Exception {
        var request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
        mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated())
                        .header("Idempotency-Key", "http-conflict").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());
        request.setAmount(AMOUNT.add(BigDecimal.ONE));
        mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated())
                        .header("Idempotency-Key", "http-conflict").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorDetails").value("Idempotency key conflict."));
        org.junit.jupiter.api.Assertions.assertEquals(1, transactionRepository.count());
    }

    @Test
    void anotherCustomerCannotReplayOriginalCustomerResponse() throws Exception {
        var request = new TransactionRequest(ACCOUNT_NUMBER, AMOUNT, DESCRIPTION);
        String body = objectMapper.writeValueAsString(request);
        mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated())
                        .header("Idempotency-Key", "private-key").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/transactions/deposit").with(authenticated("456", "ROLE_USER"))
                        .header("Idempotency-Key", "private-key").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        org.junit.jupiter.api.Assertions.assertEquals(1, transactionRepository.count());
    }
}

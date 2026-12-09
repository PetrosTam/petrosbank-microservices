package com.backendev.accountservice.integration.controller;

import com.backendev.accountservice.integration.PostgresIntegrationSupport;
import com.backendev.accountservice.messaging.AccountEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.backendev.accountservice.dto.AccountDto;
import com.backendev.accountservice.dto.CreateAccountRequest;
import com.backendev.accountservice.dto.UpdateAccountBalanceRequest;
import com.backendev.accountservice.enums.AccountStatus;
import com.backendev.accountservice.enums.AccountType;
import com.backendev.accountservice.repository.AccountRepository;
import com.backendev.accountservice.service.AccountService;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccountControllerIT extends PostgresIntegrationSupport {

    @MockitoBean
    private AccountEventPublisher isolatedEventPublisher;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountRepository accountRepository;

    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private static final String BASE_URL = "/api/v1/accounts";
    private static final String USER_ID = "123";
    private static final String EMAIL_ID = "user@example.com";

    @BeforeEach
    void setUp() {
        accountRepository.deleteAll();
    }

    @Nested
    class CreateAccountTests {

        @Test
        void testCreateAccount_Success() throws Exception {
            CreateAccountRequest request = new CreateAccountRequest();
            request.setAccountType(AccountType.SAVINGS);
            request.setAccountName("My Savings Account");

            mockMvc.perform(post(BASE_URL).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.type").value("SAVINGS"))
                    .andExpect(jsonPath("$.accountName").value("My Savings Account"))
                    .andExpect(jsonPath("$.userId").value(USER_ID));

            // Verify account saved in database
            var accounts = accountRepository.findAll();
            assertThat(accounts).isNotEmpty();
        }

        @Test
        void testCreateAccount_WithoutAccountName() throws Exception {
            CreateAccountRequest request = new CreateAccountRequest();
            request.setAccountType(AccountType.CHECKING);

            mockMvc.perform(post(BASE_URL).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated());
        }

        @Test
        void testCreateAccount_InvalidAccountType() throws Exception {
            CreateAccountRequest request = new CreateAccountRequest();
            request.setAccountType(null);  // Invalid
            request.setAccountName("Test");

            mockMvc.perform(post(BASE_URL).with(authenticated())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    class FetchAccountDetailsTests {

        @Test
        void testFetchMyAccountDetails_Success() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("My Account");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);
            Long accountNumber = createdAccount.getAccountNumber();

            mockMvc.perform(get(BASE_URL + "/me/" + accountNumber).with(authenticated()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accountNumber").value(accountNumber))
                    .andExpect(jsonPath("$.userId").value(USER_ID));
        }

        @Test
        void testFetchMyAccountDetails_AccountNotFound() throws Exception {
            mockMvc.perform(get(BASE_URL + "/me/99999").with(authenticated()))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    class FetchAccountForTransactionService {
        @Test
        void testFetchAccountDetails_Success() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.CHECKING);
            createRequest.setAccountName("Checking Account");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);
            Long accountNumber = createdAccount.getAccountNumber();

            mockMvc.perform(get(BASE_URL + "/" + accountNumber).with(authenticated()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accountNumber").value(accountNumber));
        }

        @Test
        void testFetchAccountDetails_AccessDenied() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("User Account");

            accountService.createAccount(USER_ID, EMAIL_ID, createRequest);
            var accounts = accountRepository.findAll();
            Long accountNumber = accounts.get(0).getAccountNumber();

            mockMvc.perform(get(BASE_URL + "/" + accountNumber).with(authenticated("456", "ROLE_USER")))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class ValidateAccountsForTransfer {

        @Test
        void testValidateAccountsForTransfer_Success() throws Exception {
            CreateAccountRequest request = new CreateAccountRequest();
            request.setAccountType(AccountType.SAVINGS);
            request.setAccountName("From Account");

            AccountDto fromAccount = accountService.createAccount(USER_ID, EMAIL_ID, request);

            request.setAccountName("To Account");
            AccountDto toAccount = accountService.createAccount(USER_ID, EMAIL_ID, request);

            mockMvc.perform(get(BASE_URL + "/validate-transfer").with(authenticated())
                            .header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                            .param("fromAccountNumber", fromAccount.getAccountNumber().toString())
                            .param("toAccountNumber", toAccount.getAccountNumber().toString())
                            .param("userId", USER_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.fromAccount").exists())
                    .andExpect(jsonPath("$.toAccount").exists());
        }
    }

    @Nested
    class UpdateAccountBalance {

        @Test
        void testUpdateAccountBalance_Success() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("Savings Account");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);

            UpdateAccountBalanceRequest updateRequest = new UpdateAccountBalanceRequest();

            updateRequest.setProjectionVersion(1L);
            updateRequest.setAccountNumber(createdAccount.getAccountNumber());
            updateRequest.setBalance(BigDecimal.valueOf(5000.00));

            mockMvc.perform(put(BASE_URL + "/" + createdAccount.getAccountNumber()).with(authenticated())
                            .header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(updateRequest)))
                    .andExpect(status().isOk());

            var accounts = accountRepository.findAll();
            assertThat(accounts.get(0).getBalance()).isEqualTo(BigDecimal.valueOf(5000.00));
        }
    }

    @Test
    void customerCannotOverwriteBalanceWithoutServiceCredential() throws Exception {
        CreateAccountRequest request = new CreateAccountRequest();
        request.setAccountType(AccountType.SAVINGS);
        AccountDto account = accountService.createAccount(USER_ID, EMAIL_ID, request);
        var update = new UpdateAccountBalanceRequest(account.getAccountNumber(), BigDecimal.valueOf(999), 1L);
        mockMvc.perform(put(BASE_URL + "/" + account.getAccountNumber()).with(authenticated())
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isForbidden());
        for (String credential : new String[]{"", "invalid"}) {
            mockMvc.perform(put(BASE_URL + "/" + account.getAccountNumber()).with(authenticated())
                            .header("X-PetrosBank-Internal-Token", credential)
                            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(update)))
                    .andExpect(status().isForbidden());
        }
        assertThat(accountRepository.findAll().get(0).getBalance()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void customerCannotInvokeInternalTransferValidation() throws Exception {
        CreateAccountRequest request = new CreateAccountRequest();
        request.setAccountType(AccountType.SAVINGS);
        AccountDto account = accountService.createAccount(USER_ID, EMAIL_ID, request);
        mockMvc.perform(get(BASE_URL + "/validate-transfer").with(authenticated())
                        .param("fromAccountNumber", account.getAccountNumber().toString())
                        .param("toAccountNumber", account.getAccountNumber().toString())
                        .param("userId", USER_ID))
                .andExpect(status().isForbidden());
    }

    @Test
    void accountStatusIsScopedToTheAuthenticatedOwner() throws Exception {
        CreateAccountRequest request = new CreateAccountRequest();
        request.setAccountType(AccountType.SAVINGS);
        AccountDto account = accountService.createAccount(USER_ID, EMAIL_ID, request);
        mockMvc.perform(get(BASE_URL + "/" + account.getAccountNumber() + "/status").with(authenticated()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountNumber").value(account.getAccountNumber()));
        mockMvc.perform(get(BASE_URL + "/" + account.getAccountNumber() + "/status")
                        .with(authenticated("456", "ROLE_USER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void trustedServiceCannotUseMismatchedBalanceAccountNumbers() throws Exception {
        var update = new UpdateAccountBalanceRequest(123L, BigDecimal.TEN, 1L);
        mockMvc.perform(put(BASE_URL + "/456").with(authenticated())
                        .header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(update)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transferValidationRejectsForgedUserIdEvenWithServiceCredential() throws Exception {
        CreateAccountRequest request = new CreateAccountRequest();
        request.setAccountType(AccountType.SAVINGS);
        AccountDto account = accountService.createAccount(USER_ID, EMAIL_ID, request);
        mockMvc.perform(get(BASE_URL + "/validate-transfer").with(authenticated("456", "ROLE_USER"))
                        .header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                        .param("fromAccountNumber", account.getAccountNumber().toString())
                        .param("toAccountNumber", account.getAccountNumber().toString())
                        .param("userId", USER_ID))
                .andExpect(status().isForbidden());
    }

    @Test
    void internalCredentialWithoutUserJwtIsRejected() throws Exception {
        mockMvc.perform(put(BASE_URL + "/123")
                        .header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateAccountBalanceRequest(123L, BigDecimal.TEN, 1L))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void backgroundProjectionAcceptsOnlyTrustedCredentialWithoutJwt() throws Exception {
        var create = new CreateAccountRequest();
        create.setAccountType(AccountType.SAVINGS);
        long number = accountService.createAccount(USER_ID, EMAIL_ID, create).getAccountNumber();
        var payload = objectMapper.writeValueAsString(new UpdateAccountBalanceRequest(number, BigDecimal.TEN, 1L));
        String path = "/internal/v1/balance-projections/" + number;
        mockMvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isForbidden());
        mockMvc.perform(put(path).with(authenticated()).header("X-PetrosBank-Internal-Token", "invalid")
                .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isForbidden());
        mockMvc.perform(put(path).header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isOk());
        assertThat(accountRepository.findByAccountNumber(number).orElseThrow().getBalance()).isEqualByComparingTo("10.00");
    }

    @Test
    void internalProjectionRequiresPositiveVersionAndMatchingPath() throws Exception {
        String path = "/internal/v1/balance-projections/123";
        for (Long version : new Long[]{null, 0L, -1L}) {
            var payload = objectMapper.writeValueAsString(new UpdateAccountBalanceRequest(123L, BigDecimal.TEN, version));
            mockMvc.perform(put(path).header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                    .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isBadRequest());
        }
        mockMvc.perform(put(path).header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(new UpdateAccountBalanceRequest(456L, BigDecimal.TEN, 1L))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)).andExpect(status().isUnauthorized());
    }

    @Test
    void legacyBalanceEndpointCannotBypassVersioning() throws Exception {
        var payload = objectMapper.writeValueAsString(new UpdateAccountBalanceRequest(123L, BigDecimal.TEN, null));
        mockMvc.perform(put(BASE_URL + "/123").with(authenticated()).header("X-PetrosBank-Internal-Token", INTERNAL_SECRET)
                .contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isBadRequest());
    }

    @Test
    void otherActuatorEndpointsAreForbiddenEvenForAuthenticatedUser() throws Exception {
        mockMvc.perform(get("/actuator/env").with(authenticated())).andExpect(status().isForbidden());
    }

    @Nested
    class FetchAccountForUser {

        @Test
        void testFetchAccountsForUser_Success() throws Exception {
            CreateAccountRequest request1 = new CreateAccountRequest();
            request1.setAccountType(AccountType.SAVINGS);
            request1.setAccountName("Savings");
            accountService.createAccount(USER_ID, EMAIL_ID, request1);

            CreateAccountRequest request2 = new CreateAccountRequest();
            request2.setAccountType(AccountType.CHECKING);
            request2.setAccountName("Checking");
            accountService.createAccount(USER_ID, EMAIL_ID, request2);

            mockMvc.perform(get(BASE_URL + "/me").with(authenticated()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(2)));
        }

        @Test
        void testFetchAccountsForUser_NoAccounts() throws Exception {
            mockMvc.perform(get(BASE_URL + "/me").with(authenticated()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(0)));
        }
    }

    @Nested
    class DeleteAccount{

        @Test
        void testDeleteAccount_Success() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("Account to Delete");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);

            mockMvc.perform(delete(BASE_URL + "/" + createdAccount.getAccountNumber()).with(authenticated("999", "ROLE_ADMIN")))
                    .andExpect(status().isOk());

            var accounts = accountRepository.findAll();
            assertThat(accounts).isEmpty();
        }

        @Test
        void testDeleteAccount_NonAdminForbidden() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("Account");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);

            mockMvc.perform(delete(BASE_URL + "/" + createdAccount.getAccountNumber()).with(authenticated()))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class MarkAccountFrozen{

        @Test
        void testMarkAccountFrozen_Success() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("Account");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);

            mockMvc.perform(put(BASE_URL + "/" + createdAccount.getAccountNumber() + "/status").with(authenticated("999", "ROLE_ADMIN")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("FROZEN"));

            var accounts = accountRepository.findAll();
            assertThat(accounts.get(0).getStatus()).isEqualTo(AccountStatus.FROZEN);
        }

        @Test
        void testMarkAccountFrozen_NonAdminForbidden() throws Exception {
            CreateAccountRequest createRequest = new CreateAccountRequest();
            createRequest.setAccountType(AccountType.SAVINGS);
            createRequest.setAccountName("Account");

            AccountDto createdAccount = accountService.createAccount(USER_ID, EMAIL_ID, createRequest);

            mockMvc.perform(put(BASE_URL + "/" + createdAccount.getAccountNumber() + "/status").with(authenticated()))
                    .andExpect(status().isForbidden());
        }
    }
}

package com.backendev.transactionservice.integration.config;

import com.backendev.transactionservice.client.AccountServiceClient;
import com.backendev.transactionservice.dto.AccountResponse;
import com.backendev.transactionservice.dto.TransferValidationResponse;
import com.backendev.transactionservice.dto.UpdateAccountBalanceRequest;
import org.springframework.http.ResponseEntity;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** Per-test stubs for the actual Feign bean overridden by MockitoBean. */
public final class TestFeignConfig {
    private TestFeignConfig() {}

    public static void stubAccountService(AccountServiceClient mock, long fromNumber, long toNumber, String userId) {
        AccountResponse from = account(fromNumber, userId);
        AccountResponse to = account(toNumber, "recipient-456");

        when(mock.getAccount(fromNumber)).thenReturn(ResponseEntity.ok(from));
        when(mock.getAccount(toNumber)).thenReturn(ResponseEntity.ok(to));
        when(mock.updateAccountBalance(eq(fromNumber), any(UpdateAccountBalanceRequest.class)))
                .thenReturn(ResponseEntity.ok(from));
        when(mock.updateAccountBalance(eq(toNumber), any(UpdateAccountBalanceRequest.class)))
                .thenReturn(ResponseEntity.ok(to));
        when(mock.validateTransfer(fromNumber, toNumber, userId))
                .thenReturn(ResponseEntity.ok(new TransferValidationResponse(from, to)));
    }

    private static AccountResponse account(long accountNumber, String userId) {
        AccountResponse response = new AccountResponse();
        response.setAccountNumber(accountNumber);
        response.setUserId(userId);
        response.setAccountType("SAVINGS");
        response.setStatus("ACTIVE");
        response.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        return response;
    }
}

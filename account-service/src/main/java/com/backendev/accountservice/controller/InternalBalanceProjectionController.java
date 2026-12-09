package com.backendev.accountservice.controller;

import com.backendev.accountservice.dto.AccountDto;
import com.backendev.accountservice.dto.UpdateAccountBalanceRequest;
import com.backendev.accountservice.service.AccountService;
import com.backendev.accountservice.service.InternalServiceAuthorization;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Not routed by the API gateway. Only the exact PUT operation accepts service-only authentication. */
@RestController
@RequiredArgsConstructor
public class InternalBalanceProjectionController {
    private final AccountService accounts;
    private final InternalServiceAuthorization authorization;

    @PutMapping("/internal/v1/balance-projections/{accountNumber}")
    public ResponseEntity<AccountDto> project(@PathVariable Long accountNumber,
            @Valid @RequestBody UpdateAccountBalanceRequest request,
            @RequestHeader(name = InternalServiceAuthorization.HEADER, required = false) String secret) {
        authorization.requireTrustedService(secret);
        if (!accountNumber.equals(request.getAccountNumber())) return ResponseEntity.badRequest().build();
        return ResponseEntity.ok(accounts.updateAccountBalance(request));
    }
}

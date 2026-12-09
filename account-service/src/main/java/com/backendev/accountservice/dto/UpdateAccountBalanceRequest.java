package com.backendev.accountservice.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class UpdateAccountBalanceRequest {

    @NotNull(message = "Account number is required")
    private Long accountNumber;

    @NotNull(message = "Amount is required")
    @DecimalMin(value = "0.00", message = "Balance must not be negative")
    @Digits(integer = 36, fraction = 2)
    private BigDecimal balance;

    @NotNull(message = "Projection version is required")
    @Positive
    private Long projectionVersion;
}

package com.backendev.userservice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class RefreshTokenRequest {

    @lombok.ToString.Exclude
    @jakarta.validation.constraints.Size(max = 512)
    @NotBlank(message = "Refresh token is required")
    private String refreshToken;
}
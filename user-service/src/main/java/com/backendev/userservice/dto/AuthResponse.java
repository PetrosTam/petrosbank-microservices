package com.backendev.userservice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuthResponse {

    @lombok.ToString.Exclude
    private String accessToken;
    @lombok.ToString.Exclude
    private String refreshToken;
    private String email;
    private List<String> roles;
    private Date expiration;
}

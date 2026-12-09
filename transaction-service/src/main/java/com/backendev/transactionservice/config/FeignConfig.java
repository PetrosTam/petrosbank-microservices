package com.backendev.transactionservice.config;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Value;

public class FeignConfig {

    @Bean
    public RequestInterceptor jwtRequestInterceptor(@Value("${PETROSBANK_INTERNAL_SECRET:}") String secret) {
        return new FeignJwtRequestInterceptor(secret);
    }
}

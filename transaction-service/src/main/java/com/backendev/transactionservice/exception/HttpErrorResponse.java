package com.backendev.transactionservice.exception;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;

import java.time.Instant;

@Data
@NoArgsConstructor
public class HttpErrorResponse {

    // Stable wire code, independent of Jackson enum serialization defaults.
    private String errorCode;
    private String errorMessage;
    private String errorDetails;
    private Instant timestamp;
    private String path;
    private String correlationId;

    public HttpErrorResponse(HttpStatus errorCode, String errorMessage, String errorDetails) {
        this.errorCode = errorCode == null ? null : errorCode.name();
        this.errorMessage = errorMessage;
        this.errorDetails = errorDetails;
        this.timestamp = Instant.now();
    }

    public HttpErrorResponse(
            HttpStatus errorCode,
            String errorMessage,
            String errorDetails,
            String path,
            String correlationId
    ) {
        this.errorCode = errorCode == null ? null : errorCode.name();
        this.errorMessage = errorMessage;
        this.errorDetails = errorDetails;
        this.timestamp = Instant.now();
        this.path = path;
        this.correlationId = correlationId;
    }
}
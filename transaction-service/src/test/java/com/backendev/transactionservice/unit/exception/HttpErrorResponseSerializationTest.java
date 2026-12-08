package com.backendev.transactionservice.unit.exception;

import com.backendev.transactionservice.exception.HttpErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpErrorResponseSerializationTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void preservesSymbolicErrorCodesForBothConstructors() {
        for (HttpStatus status : HttpStatus.values()) {
            HttpErrorResponse simple = new HttpErrorResponse(status, "message", "details");
            HttpErrorResponse traced = new HttpErrorResponse(
                    status, "message", "details", "/api/test", "correlation-test");

            var simpleJson = mapper.readTree(mapper.writeValueAsString(simple));
            var tracedJson = mapper.readTree(mapper.writeValueAsString(traced));

            assertEquals(mapper.valueToTree(status.name()), simpleJson.get("errorCode"));
            assertEquals(mapper.valueToTree(status.name()), tracedJson.get("errorCode"));
            assertEquals(mapper.valueToTree("message"), tracedJson.get("errorMessage"));
            assertEquals(mapper.valueToTree("details"), tracedJson.get("errorDetails"));
            assertEquals(mapper.valueToTree("/api/test"), tracedJson.get("path"));
            assertEquals(mapper.valueToTree("correlation-test"), tracedJson.get("correlationId"));
        }
    }
}

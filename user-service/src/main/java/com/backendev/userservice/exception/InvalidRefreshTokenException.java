package com.backendev.userservice.exception;

import org.springframework.security.authentication.BadCredentialsException;

/** Expected invalid/replayed refresh credential; revocation must still commit. */
public class InvalidRefreshTokenException extends BadCredentialsException {
    public InvalidRefreshTokenException() { super("Invalid refresh token."); }
}

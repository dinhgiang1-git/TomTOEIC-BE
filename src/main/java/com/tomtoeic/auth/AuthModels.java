package com.tomtoeic.auth;

import jakarta.validation.constraints.*;

public final class AuthModels {
    private AuthModels() {}
    public record Register(@NotBlank @Email @Size(max=254) String email,
                           @NotBlank @Size(min=8,max=72) String password,
                           @NotBlank @Size(max=100) String displayName) {}
    public record Login(@NotBlank @Email @Size(max=254) String email,
                        @NotBlank @Size(max=72) String password) {}
    public record Google(@NotBlank @Size(max=8192) String idToken) {}
    public record User(String id, String email, String displayName) {}
    public record Tokens(String accessToken, String tokenType, long expiresIn, User user) {}
    public record Issued(Tokens body, String refreshToken) {}
}

package com.tomtoeic.dictionary;

import com.tomtoeic.auth.AuthProperties;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class DictionaryIdentity {
    private static final String KEY_DOMAIN = "tomtoeic:hmac-key:v1:dictionary-identity";
    private final AuthProperties auth;
    private final SecretKeySpec signingKey;

    @Autowired
    public DictionaryIdentity(AuthProperties auth, @Value("${app.security.hmac-secret:}") String hmacSecret) {
        this.auth = auth;
        String baseSecret = (hmacSecret != null && !hmacSecret.isBlank()) ? hmacSecret : auth.jwtSecret();
        this.signingKey = deriveKey(baseSecret.getBytes(StandardCharsets.UTF_8), KEY_DOMAIN);
    }

    public DictionaryIdentity(AuthProperties auth) {
        this(auth, "");
    }

    public static SecretKeySpec deriveKey(byte[] masterSecret, String domain) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(masterSecret, "HmacSHA256"));
            byte[] derived = mac.doFinal(domain.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(derived, "HmacSHA256");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public record Identity(String scope, String quota, boolean signedIn, String user) {}

    String sign(String v) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(signingKey);
            return HexFormat.of().formatHex(mac.doFinal(v.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hash(String v) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Identity resolve(String user, HttpServletRequest request, HttpServletResponse response) {
        if (user != null) return new Identity(sign("user:" + user), sign("quota:user:" + user), true, user);
        String value = null;
        if (request.getCookies() != null) {
            for (var c : request.getCookies()) {
                if (c.getName().equals("tomdict_guest")) value = c.getValue();
            }
        }
        boolean valid = false;
        if (value != null && value.matches("[0-9a-f-]{36}\\.[0-9a-f]{64}")) {
            int dot = value.indexOf('.');
            valid = MessageDigest.isEqual(
                sign("guest:" + value.substring(0, dot)).getBytes(StandardCharsets.UTF_8),
                value.substring(dot + 1).getBytes(StandardCharsets.UTF_8)
            );
        }
        if (!valid) {
            String id = UUID.randomUUID().toString();
            value = id + "." + sign("guest:" + id);
            response.addHeader(
                "Set-Cookie",
                ResponseCookie.from("tomdict_guest", value)
                    .httpOnly(true)
                    .secure(auth.cookieSecure())
                    .sameSite(auth.cookieSameSite())
                    .path("/api/dictionary")
                    .maxAge(java.time.Duration.ofDays(30))
                    .build()
                    .toString()
            );
        }
        // Never use caller-controlled X-Forwarded-For. Guest cache isolation uses a separate signed cookie, NOT IP.
        return new Identity(sign("cache:" + value), sign("quota:socket:" + request.getRemoteAddr()), false, null);
    }
}

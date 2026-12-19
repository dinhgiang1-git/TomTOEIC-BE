package com.tomtoeic.security;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/security")
public class PayloadHandshakeController {
    private final PayloadCryptoService crypto;

    public PayloadHandshakeController(PayloadCryptoService crypto) {
        this.crypto = crypto;
    }

    public record HandshakeRequest(String clientPublicKey) {}

    @PostMapping("/handshake")
    public ResponseEntity<PayloadCryptoService.HandshakeResult> handshake(@RequestBody HandshakeRequest request) {
        if (request == null || request.clientPublicKey() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu khóa phiên.");
        }
        try {
            PayloadCryptoService.HandshakeResult result = crypto.handshake(request.clientPublicKey());
            return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(result);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }
}

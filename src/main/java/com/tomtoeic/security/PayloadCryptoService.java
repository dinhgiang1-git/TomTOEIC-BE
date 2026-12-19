package com.tomtoeic.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Ephemeral per-browser-session payload encryption using ECDH (P-256) + HKDF-SHA256 + AES-256-GCM.
 * Keys live strictly in memory with bounded capacity and TTL; nothing is persisted or hardcoded on the client.
 */
@Service
public class PayloadCryptoService {
    public static final byte PROTOCOL_VERSION = 0x01;
    public static final int IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int SALT_LENGTH = 16;
    private static final int SESSION_ID_BYTES = 24;
    private static final int MAX_CLIENT_KEY_BYTES = 256;
    private static final int MAX_SESSIONS = 20_000;
    private static final String INFO_PREFIX = "tomtoeic-payload-v1:";

    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, SessionEntry> sessions = new ConcurrentHashMap<>();
    private final long sessionTtlMillis;
    private final Clock clock;

    public record HandshakeResult(String sessionId, String serverPublicKey, String salt, long expiresAt) {}

    private record SessionEntry(SecretKey aesKey, long expiresAtMillis) {}

    @Autowired
    public PayloadCryptoService(
        @Value("${app.payload-encryption.session-ttl:30m}") Duration sessionTtl
    ) {
        this(sessionTtl, Clock.systemUTC());
    }

    PayloadCryptoService(Duration sessionTtl, Clock clock) {
        long ttlMs = sessionTtl == null ? Duration.ofMinutes(30).toMillis() : sessionTtl.toMillis();
        this.sessionTtlMillis = Math.max(Duration.ofMinutes(1).toMillis(), ttlMs);
        this.clock = clock;
    }

    public HandshakeResult handshake(String clientPublicKeyBase64) {
        if (clientPublicKeyBase64 == null || clientPublicKeyBase64.isBlank()) {
            throw new IllegalArgumentException("Thiếu khóa công khai.");
        }
        byte[] clientKeyBytes;
        try {
            clientKeyBytes = Base64.getDecoder().decode(clientPublicKeyBase64.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Khóa công khai không hợp lệ.");
        }
        if (clientKeyBytes.length == 0 || clientKeyBytes.length > MAX_CLIENT_KEY_BYTES) {
            throw new IllegalArgumentException("Kích thước khóa công khai không hợp lệ.");
        }

        try {
            PublicKey clientPublic = KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(clientKeyBytes));
            if (!(clientPublic instanceof ECPublicKey ecPub) || ecPub.getParams().getCurve().getField().getFieldSize() != 256) {
                throw new IllegalArgumentException("Chỉ hỗ trợ khóa ECDH P-256.");
            }

            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"), random);
            KeyPair serverPair = kpg.generateKeyPair();

            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(serverPair.getPrivate());
            agreement.doPhase(clientPublic, true);
            byte[] sharedSecret = agreement.generateSecret();

            byte[] salt = new byte[SALT_LENGTH];
            random.nextBytes(salt);

            byte[] sidBytes = new byte[SESSION_ID_BYTES];
            random.nextBytes(sidBytes);
            String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(sidBytes);

            byte[] info = (INFO_PREFIX + sessionId).getBytes(StandardCharsets.UTF_8);
            byte[] keyBytes = hkdfSha256(sharedSecret, salt, info);
            SecretKey aesKey = new SecretKeySpec(keyBytes, "AES");

            long now = clock.millis();
            long expiresAt = now + sessionTtlMillis;
            enforceCapacity(now);
            sessions.put(sessionId, new SessionEntry(aesKey, expiresAt));

            String serverPublicKey = Base64.getEncoder().encodeToString(serverPair.getPublic().getEncoded());
            String saltBase64 = Base64.getEncoder().encodeToString(salt);
            return new HandshakeResult(sessionId, serverPublicKey, saltBase64, expiresAt);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("Không thể thiết lập phiên mã hóa.");
        }
    }

    public boolean hasValidSession(String sessionId) {
        return getValidEntry(sessionId) != null;
    }

    /**
     * Encrypts plaintext into wire format: [0x01][12-byte IV][ciphertext + 16-byte GCM tag].
     * Returns null if session is missing or expired.
     */
    public byte[] encrypt(String sessionId, byte[] plaintext) {
        SessionEntry entry = getValidEntry(sessionId);
        if (entry == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, entry.aesKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(sessionId.getBytes(StandardCharsets.UTF_8));
            byte[] cipherText = cipher.doFinal(plaintext);

            byte[] packet = new byte[1 + IV_LENGTH + cipherText.length];
            packet[0] = PROTOCOL_VERSION;
            System.arraycopy(iv, 0, packet, 1, IV_LENGTH);
            System.arraycopy(cipherText, 0, packet, 1 + IV_LENGTH, cipherText.length);
            return packet;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Lỗi mã hóa dữ liệu phản hồi.", ex);
        }
    }

    public void clearSessions() {
        sessions.clear();
    }

    private SessionEntry getValidEntry(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        SessionEntry entry = sessions.get(sessionId);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAtMillis() <= clock.millis()) {
            sessions.remove(sessionId, entry);
            return null;
        }
        return entry;
    }

    private void enforceCapacity(long now) {
        if (sessions.size() < MAX_SESSIONS) {
            return;
        }
        for (Map.Entry<String, SessionEntry> entry : sessions.entrySet()) {
            if (entry.getValue().expiresAtMillis() <= now) {
                sessions.remove(entry.getKey(), entry.getValue());
            }
        }
        if (sessions.size() >= MAX_SESSIONS) {
            Iterator<String> it = sessions.keySet().iterator();
            if (it.hasNext()) {
                sessions.remove(it.next());
            }
        }
    }

    private static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info) throws GeneralSecurityException {
        Mac extract = Mac.getInstance("HmacSHA256");
        extract.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = extract.doFinal(ikm);

        Mac expand = Mac.getInstance("HmacSHA256");
        expand.init(new SecretKeySpec(prk, "HmacSHA256"));
        expand.update(info);
        expand.update((byte) 0x01);
        return expand.doFinal();
    }
}

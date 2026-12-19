package com.tomtoeic.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "app.auth.allowed-origins=http://localhost:3000",
    "app.payload-encryption.enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PayloadEncryptionIntegrationTest {
    private static final String ORIGIN = "http://localhost:3000";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void handshakeRejectsUntrustedOrMissingOrigin() throws Exception {
        KeyPair clientPair = generateP256Pair();
        String body = "{\"clientPublicKey\":\"" + Base64.getEncoder().encodeToString(clientPair.getPublic().getEncoded()) + "\"}";

        mvc.perform(post("/api/security/handshake")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/security/handshake")
                .header("Origin", "https://evil.example")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isForbidden());
    }

    @Test
    void handshakeAndSampleExamRoundTripEncryptsPayloadOnTheWire() throws Exception {
        KeyPair clientPair = generateP256Pair();
        String clientPubB64 = Base64.getEncoder().encodeToString(clientPair.getPublic().getEncoded());

        var handshakeRes = mvc.perform(post("/api/security/handshake")
                .header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientPublicKey\":\"" + clientPubB64 + "\"}"))
            .andExpect(status().isOk())
            .andReturn();

        JsonNode handshake = objectMapper.readTree(handshakeRes.getResponse().getContentAsString());
        String sessionId = handshake.get("sessionId").asText();
        String serverPubB64 = handshake.get("serverPublicKey").asText();
        String saltB64 = handshake.get("salt").asText();
        assertThat(sessionId).isNotBlank();
        assertThat(handshake.get("expiresAt").asLong()).isGreaterThan(System.currentTimeMillis());

        byte[] aesKey = deriveClientAesKey(clientPair, serverPubB64, saltB64, sessionId);

        var encryptedRes = mvc.perform(get("/api/exams/samples/1")
                .header("Origin", ORIGIN)
                .header(PayloadEncryptionFilter.HEADER_SESSION, sessionId)
                .header(PayloadEncryptionFilter.HEADER_ACCEPT, PayloadEncryptionFilter.ACCEPT_V1))
            .andExpect(status().isOk())
            .andExpect(header().string(PayloadEncryptionFilter.HEADER_ENCRYPTED, "1"))
            .andExpect(header().string("Content-Type", MediaType.APPLICATION_OCTET_STREAM_VALUE))
            .andReturn();

        byte[] wire = encryptedRes.getResponse().getContentAsByteArray();
        String wireText = new String(wire, StandardCharsets.ISO_8859_1);
        assertThat(wireText).doesNotContain("totalQuestions").doesNotContain("Sample TOEIC");

        byte[] plaintext = decryptWirePacket(aesKey, sessionId, wire);
        JsonNode paper = objectMapper.readTree(plaintext);
        assertThat(paper.get("totalQuestions").asInt()).isEqualTo(200);
        assertThat(paper.get("parts").size()).isEqualTo(7);
    }

    @Test
    void expiredOrUnknownSessionReturns428WithRefreshHeaderAndInvalidSampleReturns404() throws Exception {
        mvc.perform(get("/api/exams/samples/1")
                .header("Origin", ORIGIN)
                .header(PayloadEncryptionFilter.HEADER_SESSION, "unknown-session-id")
                .header(PayloadEncryptionFilter.HEADER_ACCEPT, PayloadEncryptionFilter.ACCEPT_V1))
            .andExpect(status().isPreconditionRequired())
            .andExpect(header().string(PayloadEncryptionFilter.HEADER_SESSION_EXPIRED, "1"));

        mvc.perform(get("/api/exams/samples/0")).andExpect(status().isNotFound());
        mvc.perform(get("/api/exams/samples/11")).andExpect(status().isNotFound());
    }

    @Test
    void corsAllowsEncryptionHeadersAndExposesDecryptionHeaders() throws Exception {
        mvc.perform(options("/api/exams/samples/1")
                .header("Origin", ORIGIN)
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "x-payload-session,x-payload-accept"))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN));
    }

    private static KeyPair generateP256Pair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static byte[] deriveClientAesKey(KeyPair clientPair, String serverPubB64, String saltB64, String sessionId) throws Exception {
        PublicKey serverPub = KeyFactory.getInstance("EC")
            .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(serverPubB64)));
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(clientPair.getPrivate());
        ka.doPhase(serverPub, true);
        byte[] shared = ka.generateSecret();

        byte[] salt = Base64.getDecoder().decode(saltB64);
        Mac extract = Mac.getInstance("HmacSHA256");
        extract.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = extract.doFinal(shared);

        Mac expand = Mac.getInstance("HmacSHA256");
        expand.init(new SecretKeySpec(prk, "HmacSHA256"));
        expand.update(("tomtoeic-payload-v1:" + sessionId).getBytes(StandardCharsets.UTF_8));
        expand.update((byte) 0x01);
        return expand.doFinal();
    }

    private static byte[] decryptWirePacket(byte[] aesKey, String sessionId, byte[] packet) throws Exception {
        assertThat(packet[0]).isEqualTo(PayloadCryptoService.PROTOCOL_VERSION);
        byte[] iv = Arrays.copyOfRange(packet, 1, 1 + PayloadCryptoService.IV_LENGTH);
        byte[] ciphertext = Arrays.copyOfRange(packet, 1 + PayloadCryptoService.IV_LENGTH, packet.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(sessionId.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(ciphertext);
    }
}

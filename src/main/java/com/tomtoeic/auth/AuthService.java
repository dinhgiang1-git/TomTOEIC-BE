package com.tomtoeic.auth;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.github.f4b6a3.ulid.UlidCreator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static com.tomtoeic.auth.AuthModels.*;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_ROTATED_TOKENS = 10_000;

    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final AuthProperties p;
    private final GoogleIdentity google;
    private final String dummyHash;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, RotatedToken> rotatedTokens = new ConcurrentHashMap<>();

    public AuthService(JdbcClient db, PasswordEncoder passwords, JwtEncoder encoder, AuthProperties p, GoogleIdentity google) {
        this.db=db; this.passwords=passwords; this.encoder=encoder; this.p=p; this.google=google;
        this.dummyHash=passwords.encode(UUID.randomUUID().toString());
    }
    @Transactional public Issued register(Register request) {
        checkPassword(request.password());
        String name = request.displayName().strip();
        if (name.isBlank()) throw new ResponseStatusException(BAD_REQUEST, "Tên không được để trống.");
        User user = new User(id(), email(request.email()), name);
        db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES (:id,:email,:name,:hash)")
            .param("id",user.id()).param("email",user.email()).param("name",user.displayName()).param("hash", passwords.encode(request.password())).update();
        log.info("auth.register.success userId={}", user.id());
        return createSession(user);
    }
    @Transactional public Issued login(Login request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) throw new ResponseStatusException(BAD_REQUEST,"Mật khẩu tối đa 72 byte UTF-8.");
        var rows = db.sql("SELECT id,email,display_name,avatar_url,role,password_hash FROM auth.users WHERE email=:email")
            .param("email",email(request.email())).query((rs,n) -> new Credentials(new User(rs.getString("id"),rs.getString("email"),rs.getString("display_name"),rs.getString("avatar_url"),rs.getString("role")),rs.getString("password_hash"))).list();
        Credentials found = rows.isEmpty() ? null : rows.getFirst();
        boolean valid = passwords.matches(request.password(), found == null || found.hash()==null ? dummyHash : found.hash());
        if (!valid || found == null || found.hash()==null) {
            log.warn("auth.login.failed reason={}", found == null ? "unknown_account" : "invalid_credentials");
            throw new ResponseStatusException(UNAUTHORIZED,"Email hoặc mật khẩu không đúng.");
        }
        log.info("auth.login.success userId={}", found.user().id());
        return createSession(found.user());
    }
    @Transactional public Issued google(String token) {
        GoogleIdentity.Identity identity = google.verify(token);
        var existing = db.sql("SELECT id,email,display_name,avatar_url,role FROM auth.users WHERE google_subject=:sub").param("sub",identity.subject()).query(User.class).optional();
        if (existing.isPresent()) {
            db.sql("UPDATE auth.users SET avatar_url=:avatar WHERE id=:id").param("avatar",identity.avatarUrl(),java.sql.Types.VARCHAR).param("id",existing.get().id()).update();
            log.info("auth.google.login userId={} created=false", existing.get().id());
            return createSession(existing.get());
        }
        // Never link an existing password account solely by matching email.
        if (db.sql("SELECT count(*) FROM auth.users WHERE email=:email").param("email",email(identity.email())).query(Long.class).single() != 0)
            throw new ResponseStatusException(CONFLICT,"Email này đã có tài khoản. Hãy đăng nhập bằng mật khẩu.");
        String verifiedEmail = email(identity.email());
        String role = p.adminGoogleEmail() != null && verifiedEmail.equals(email(p.adminGoogleEmail())) ? "ADMIN" : "USER";
        User user = new User(id(),verifiedEmail,identity.name(),identity.avatarUrl(),role);
        db.sql("INSERT INTO auth.users(id,email,display_name,google_subject,avatar_url,role) VALUES(:id,:email,:name,:sub,:avatar,:role)")
            .param("id",user.id()).param("email",user.email()).param("name",user.displayName()).param("sub",identity.subject())
            .param("avatar",user.avatarUrl(),java.sql.Types.VARCHAR).param("role",user.role()).update();
        log.info("auth.google.login userId={} created=true", user.id());
        return createSession(user);
    }
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Issued refresh(String token) {
        if (token == null || token.length() > 128) throw unauthorized();
        String tokenHash = hash(token);
        Instant now = Instant.now();
        var found = db.sql("SELECT id,user_id,expires_at,revoked_at FROM auth.sessions WHERE refresh_hash=:hash FOR UPDATE")
            .param("hash",tokenHash).query((rs,n) -> new Session(rs.getString("id"),rs.getString("user_id"),rs.getTimestamp("expires_at").toInstant(),rs.getTimestamp("revoked_at") != null)).optional();
        if (found.isEmpty()) {
            RotatedToken reused = rotatedTokens.remove(tokenHash);
            if (reused != null && reused.expiresAt().isAfter(now)) {
                int revoked = db.sql("UPDATE auth.sessions SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=:uid AND revoked_at IS NULL")
                    .param("uid", reused.userId()).update();
                log.warn("auth.refresh.reuse_detected userId={} sessionId={} revokedSessions={}", reused.userId(), reused.sessionId(), revoked);
            } else {
                log.warn("auth.refresh.rejected reason=unknown_token");
            }
            throw unauthorized();
        }
        Session session = found.get();
        if (session.revoked()) {
            log.warn("auth.refresh.rejected reason=revoked userId={} sessionId={}", session.userId(), session.id());
            throw unauthorized();
        }
        if (!session.expires().isAfter(now)) {
            log.warn("auth.refresh.rejected reason=expired userId={} sessionId={}", session.userId(), session.id());
            throw unauthorized();
        }
        User currentUser = user(session.userId());
        String next = refreshToken();
        db.sql("UPDATE auth.sessions SET refresh_hash=:hash WHERE id=:id").param("hash",hash(next)).param("id",session.id()).update();
        rememberRotatedToken(tokenHash, new RotatedToken(session.id(), session.userId(), session.expires()), now);
        return issue(currentUser,session.id(),next);
    }
    @Transactional public void logout(String refresh, Jwt jwt) {
        if (refresh != null && refresh.length() <= 128) db.sql("UPDATE auth.sessions SET revoked_at=CURRENT_TIMESTAMP WHERE refresh_hash=:hash AND revoked_at IS NULL").param("hash",hash(refresh)).update();
        if (jwt != null) db.sql("UPDATE auth.sessions SET revoked_at=CURRENT_TIMESTAMP WHERE id=:id AND user_id=:uid AND revoked_at IS NULL")
            .param("id",jwt.getClaimAsString("sid")).param("uid",jwt.getSubject()).update();
    }
    // Keep the stored admin permission separate from the non-delegable owner identity.
    public static final String EFFECTIVE_ROLE = """
        CASE WHEN role='ADMIN' AND google_subject IS NOT NULL AND email=:ownerEmail
             THEN 'OWNER' ELSE role END AS role
        """;

    public String ownerEmail() {
        return p.adminGoogleEmail() == null ? "" : email(p.adminGoogleEmail());
    }

    public User user(String id) {
        return db.sql("SELECT id,email,display_name,avatar_url," + EFFECTIVE_ROLE + " FROM auth.users WHERE id=:id")
            .param("ownerEmail", ownerEmail()).param("id",id).query(User.class).optional().orElseThrow(AuthService::unauthorized);
    }
    @Transactional public void setPassword(String userId, Password request) {
        checkPassword(request.password());
        String stored = db.sql("SELECT COALESCE(password_hash,'') AS password_hash FROM auth.users WHERE id=:id").param("id",userId)
            .query((rs,n) -> rs.getString("password_hash")).single();
        if (!stored.isEmpty() && (request.currentPassword() == null || !passwords.matches(request.currentPassword(),stored))) {
            log.warn("auth.password.change_rejected userId={} reason=invalid_current_password", userId);
            throw new ResponseStatusException(BAD_REQUEST,"Mật khẩu hiện tại không đúng.");
        }
        db.sql("UPDATE auth.users SET password_hash=:hash WHERE id=:id")
            .param("hash",passwords.encode(request.password())).param("id",userId).update();
        int revoked = db.sql("UPDATE auth.sessions SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=:id AND revoked_at IS NULL")
            .param("id",userId).update();
        log.info("auth.password.changed userId={} revokedSessions={}", userId, revoked);
    }
    @Transactional public void deactivate(String userId) {
        db.sql("UPDATE auth.users SET deactivated_at=CURRENT_TIMESTAMP WHERE id=:id").param("id",userId).update();
        int revoked = db.sql("UPDATE auth.sessions SET revoked_at=CURRENT_TIMESTAMP WHERE user_id=:id AND revoked_at IS NULL").param("id",userId).update();
        log.info("auth.account.deactivated userId={} revokedSessions={}", userId, revoked);
    }
    private Issued createSession(User user) {
        db.sql("UPDATE auth.users SET deactivated_at=NULL WHERE id=:id").param("id",user.id()).update();
        String sid=id(), token=refreshToken();
        db.sql("INSERT INTO auth.sessions(id,user_id,refresh_hash,expires_at) VALUES(:id,:uid,:hash,:expires)")
            .param("id",sid).param("uid",user.id()).param("hash",hash(token)).param("expires",Instant.now().plus(p.refreshTtl()).atOffset(ZoneOffset.UTC)).update();
        return issue(user(user.id()),sid,token);
    }
    private Issued issue(User user, String sid, String refresh) {
        Instant now=Instant.now();
        JwtClaimsSet claims=JwtClaimsSet.builder().issuer(p.issuer()).subject(user.id()).issuedAt(now).expiresAt(now.plus(p.accessTtl()))
            .id(id()).claim("sid",sid).build();
        String access=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims)).getTokenValue();
        return new Issued(new Tokens(access,"Bearer",p.accessTtl().toSeconds(),user),refresh);
    }
    private void rememberRotatedToken(String hash, RotatedToken entry, Instant now) {
        if (rotatedTokens.size() >= MAX_ROTATED_TOKENS) {
            rotatedTokens.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
            if (rotatedTokens.size() >= MAX_ROTATED_TOKENS) {
                var it = rotatedTokens.keySet().iterator();
                if (it.hasNext()) rotatedTokens.remove(it.next());
            }
        }
        rotatedTokens.put(hash, entry);
    }
    private String refreshToken() { byte[] bytes=new byte[32]; random.nextBytes(bytes); return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private static String email(String value) { return value.strip().toLowerCase(Locale.ROOT); }
    private static String id() { return UlidCreator.getMonotonicUlid().toString(); }
    private static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH)
            throw new ResponseStatusException(BAD_REQUEST,"Mật khẩu phải có ít nhất 8 ký tự.");
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new ResponseStatusException(BAD_REQUEST,"Mật khẩu tối đa 72 byte UTF-8.");
    }
    private static ResponseStatusException unauthorized() { return new ResponseStatusException(UNAUTHORIZED,"Phiên đăng nhập đã hết hạn."); }
    private record Credentials(User user,String hash) {}
    private record Session(String id,String userId,Instant expires,boolean revoked) {}
    private record RotatedToken(String sessionId,String userId,Instant expiresAt) {}
}

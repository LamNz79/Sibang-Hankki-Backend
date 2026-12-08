package com.sibang.hankki.waitlist.application;

import com.sibang.hankki.waitlist.application.port.in.MemberTokenUseCase;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Short-lived member QR token: base64url(userId:expiryEpochSeconds) + "." + base64url(HMAC-SHA256).
 * The QR never carries a bare user id that a tablet could accept without the signature.
 */
@Service
public class MemberTokenService implements MemberTokenUseCase {

    static final Duration TTL = Duration.ofSeconds(120);
    private static final Logger log = LoggerFactory.getLogger(MemberTokenService.class);
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final byte[] secret;
    private final Clock clock;

    public MemberTokenService(@Value("${WAITLIST_MEMBER_TOKEN_SECRET:}") String secret, Clock clock) {
        if (secret.isBlank()) {
            // shortcut: a random per-process secret works for one instance; set the env var before scaling out.
            log.warn("WAITLIST_MEMBER_TOKEN_SECRET is not set; member QR tokens use a random per-process secret");
            this.secret = new byte[32];
            new SecureRandom().nextBytes(this.secret);
        } else {
            this.secret = secret.getBytes(StandardCharsets.UTF_8);
        }
        this.clock = clock;
    }

    @Override
    public IssuedMemberToken issue(UUID userId) {
        Instant expiresAt = clock.instant().plus(TTL);
        String payload = ENCODER.encodeToString(
                (userId + ":" + expiresAt.getEpochSecond()).getBytes(StandardCharsets.UTF_8));
        return new IssuedMemberToken(payload + "." + ENCODER.encodeToString(sign(payload)), expiresAt);
    }

    @Override
    public Optional<UUID> verify(String token) {
        if (token == null) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 2) {
            return Optional.empty();
        }
        try {
            if (!MessageDigest.isEqual(sign(parts[0]), DECODER.decode(parts[1]))) {
                return Optional.empty();
            }
            String[] fields = new String(DECODER.decode(parts[0]), StandardCharsets.UTF_8).split(":");
            if (fields.length != 2 || !clock.instant().isBefore(Instant.ofEpochSecond(Long.parseLong(fields[1])))) {
                return Optional.empty();
            }
            return Optional.of(UUID.fromString(fields[0]));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

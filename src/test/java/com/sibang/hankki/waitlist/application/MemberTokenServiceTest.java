package com.sibang.hankki.waitlist.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MemberTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final UUID USER = UUID.fromString("70000000-0000-0000-0000-000000000001");

    private final MemberTokenService issuer = service("secret-one", NOW);

    @Test
    void validTokenResolvesTheUserUntilItExpires() {
        var issued = issuer.issue(USER);

        assertThat(issued.expiresAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(issued.token()).doesNotContain(USER.toString());
        assertThat(service("secret-one", NOW.plusSeconds(119)).verify(issued.token())).contains(USER);
        assertThat(service("secret-one", NOW.plusSeconds(120)).verify(issued.token())).isEmpty();
    }

    @Test
    void tamperedOrForeignTokensAreRejected() {
        String token = issuer.issue(USER).token();
        String[] parts = token.split("\\.");
        String otherUser = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                (UUID.randomUUID() + ":" + NOW.plusSeconds(120).getEpochSecond()).getBytes());

        assertThat(issuer.verify(otherUser + "." + parts[1])).isEmpty();
        assertThat(issuer.verify(parts[0] + "." + parts[1].substring(1) + "A")).isEmpty();
        assertThat(service("secret-two", NOW).verify(token)).isEmpty();
        assertThat(issuer.verify(USER.toString())).isEmpty();
        assertThat(issuer.verify("a.b.c")).isEmpty();
        assertThat(issuer.verify(null)).isEmpty();
    }

    private static MemberTokenService service(String secret, Instant now) {
        return new MemberTokenService(secret, Clock.fixed(now, ZoneOffset.UTC));
    }
}

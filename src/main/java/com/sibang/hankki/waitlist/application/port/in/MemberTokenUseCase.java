package com.sibang.hankki.waitlist.application.port.in;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface MemberTokenUseCase {

    IssuedMemberToken issue(UUID userId);

    /** The user id of a valid, unexpired, untampered token. */
    Optional<UUID> verify(String token);

    record IssuedMemberToken(String token, Instant expiresAt) {
    }
}

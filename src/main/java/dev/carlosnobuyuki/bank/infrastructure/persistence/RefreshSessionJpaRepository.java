package dev.carlosnobuyuki.bank.infrastructure.persistence;

import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

// Flush and clear for the same reason as RefreshTokenJpaRepository.markUsed.
interface RefreshSessionJpaRepository extends JpaRepository<RefreshSessionEntity, UUID> {

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update RefreshSessionEntity s set s.revokedAt = :now, s.revokeReason = :reason"
          + " where s.id = :id and s.revokedAt is null")
  int revoke(UUID id, RevokeReason reason, Instant now);

  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update RefreshSessionEntity s set s.revokedAt = :now, s.revokeReason = :reason"
          + " where s.userId = :userId and s.revokedAt is null and s.expiresAt > :now")
  int revokeActiveByUser(UUID userId, RevokeReason reason, Instant now);
}

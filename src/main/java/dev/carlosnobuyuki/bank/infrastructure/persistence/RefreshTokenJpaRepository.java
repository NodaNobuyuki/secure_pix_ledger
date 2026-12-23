package dev.carlosnobuyuki.bank.infrastructure.persistence;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface RefreshTokenJpaRepository extends JpaRepository<RefreshTokenEntity, String> {

  // Check and write in one statement: a concurrent call waits for the row lock, then sees used_at
  // set and updates nothing. Reading first and writing later would let both through.
  // The query bypasses the persistence context, so flush what is pending before it and drop the
  // cached entities after it; otherwise a later read would return the row as it was.
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      "update RefreshTokenEntity t set t.usedAt = :now"
          + " where t.tokenHash = :tokenHash and t.usedAt is null")
  int markUsed(String tokenHash, Instant now);
}

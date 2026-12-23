package dev.carlosnobuyuki.bank.domain.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * An opaque refresh token in plaintext, as the client holds it (ADR-0016). Only its {@link #hash()}
 * is ever stored. The fixed prefix lets secret scanners and log filters recognize a leaked token.
 */
public record RefreshToken(String value) {

  private static final String PREFIX = "spl_rt_";
  private static final int RANDOM_BYTES = 32;
  // 32 bytes in base64url without padding.
  private static final Pattern FORMAT = Pattern.compile(PREFIX + "[A-Za-z0-9_-]{43}");
  private static final SecureRandom RANDOM = new SecureRandom();

  public RefreshToken {
    Objects.requireNonNull(value, "value");
    if (!FORMAT.matcher(value).matches()) {
      throw new IllegalArgumentException("malformed refresh token");
    }
  }

  public static RefreshToken random() {
    byte[] bytes = new byte[RANDOM_BYTES];
    RANDOM.nextBytes(bytes);
    return new RefreshToken(PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
  }

  /** Reads client input; empty if it could never have been one of our tokens. */
  public static Optional<RefreshToken> parse(String raw) {
    Objects.requireNonNull(raw, "raw");
    return FORMAT.matcher(raw).matches() ? Optional.of(new RefreshToken(raw)) : Optional.empty();
  }

  /**
   * Hex SHA-256 of the whole token. A fast hash is enough here, unlike for passwords: nobody can
   * guess 256 random bits, however quickly they can test a guess.
   */
  public String hash() {
    try {
      MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(sha256.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      // Every Java platform is required to ship SHA-256.
      throw new IllegalStateException(e);
    }
  }

  @Override
  public String toString() {
    return "RefreshToken[***]";
  }
}

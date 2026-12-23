package dev.carlosnobuyuki.bank.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RefreshTokenTest {

  private static final String VALUE = "spl_rt_" + "A".repeat(43);

  @Test
  void randomTokensAreWellFormedAndDifferent() {
    RefreshToken token = RefreshToken.random();

    assertThat(token.value()).matches("spl_rt_[A-Za-z0-9_-]{43}");
    assertThat(RefreshToken.parse(token.value())).contains(token);
    assertThat(RefreshToken.random()).isNotEqualTo(token);
  }

  @Test
  void hashIsTheSha256OfTheWholeTokenInHex() {
    // printf 'spl_rt_AAA...' | sha256sum
    assertThat(new RefreshToken(VALUE).hash())
        .isEqualTo("6544a77c044f8a2930ae759b219236f072cd551488f885a622cf42f660dba2ed");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "spl_rt_",
        "spl_rt_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // one character short
        "spl_rt_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // one too many
        "spl_rt_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", // padding
        "SPL_RT_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // wrong case
        " spl_rt_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "spl_rt_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\n",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" // no prefix
      })
  void malformedInputIsNotAToken(String raw) {
    assertThat(RefreshToken.parse(raw)).isEmpty();
    assertThatThrownBy(() -> new RefreshToken(raw)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void neverPrintsTheValue() {
    assertThat(new RefreshToken(VALUE).toString()).doesNotContain("AAA");
    // The exception may be logged, and a nearly right token is still a hint at the real one.
    assertThatThrownBy(() -> new RefreshToken(VALUE + "A")).message().doesNotContain("AAA");
  }
}

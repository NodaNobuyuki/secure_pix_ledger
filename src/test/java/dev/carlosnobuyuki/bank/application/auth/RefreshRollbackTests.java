package dev.carlosnobuyuki.bank.application.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import dev.carlosnobuyuki.bank.AuthFixture;
import dev.carlosnobuyuki.bank.IntegrationTest;
import dev.carlosnobuyuki.bank.application.port.AccessTokenIssuer;
import dev.carlosnobuyuki.bank.domain.auth.RefreshToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * A refresh that fails on our side must not cost the client its session. The refusals that must
 * commit are the opposite case, covered by {@link ParallelRefreshTests}.
 */
@IntegrationTest
class RefreshRollbackTests {

  @Autowired SessionService sessions;
  @Autowired AuthFixture auth;
  @MockitoSpyBean AccessTokenIssuer accessTokens;

  @Test
  void aServerErrorLeavesTheTokenUnused() {
    RefreshToken token = auth.newCustomer().refreshToken();
    doThrow(new IllegalStateException("signing failed")).when(accessTokens).issue(any(), any());
    assertThatThrownBy(() -> sessions.refresh(token)).hasMessage("signing failed");
    doCallRealMethod().when(accessTokens).issue(any(), any());

    // Had the failed attempt committed, this retry would look like reuse and end the session.
    assertThat(sessions.refresh(token).refreshToken()).isNotEqualTo(token);
  }
}

package dev.carlosnobuyuki.bank.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.carlosnobuyuki.bank.AuthFixture;
import dev.carlosnobuyuki.bank.AuthFixture.LoggedIn;
import dev.carlosnobuyuki.bank.IntegrationTest;
import dev.carlosnobuyuki.bank.MutableClock;
import dev.carlosnobuyuki.bank.domain.auth.RefreshToken;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@IntegrationTest
@AutoConfigureMockMvc
class AuthApiTests {

  private static final String PASSWORD = "correct horse battery";

  @Autowired MockMvcTester mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired JwtDecoder decoder;
  @Autowired AuthFixture auth;
  @Autowired MutableClock clock;

  @Test
  void registersACustomerWithAnArgon2idHash() throws Exception {
    String username = uniqueUsername();

    MvcTestResult result = register(username, PASSWORD);

    assertThat(result).hasStatus(HttpStatus.CREATED);
    assertThat(result).bodyJson().extractingPath("$.username").isEqualTo(username);
    String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    Map<String, Object> row = jdbc.queryForMap("SELECT * FROM users WHERE id = ?::uuid", id);
    assertThat(row).containsEntry("username", username).containsEntry("role", "CUSTOMER");
    assertThat((String) row.get("password_hash"))
        .startsWith("{argon2}$argon2id$")
        .doesNotContain(PASSWORD);
  }

  @Test
  void responseNeverContainsThePasswordOrItsHash() throws Exception {
    String body = register(uniqueUsername(), PASSWORD).getResponse().getContentAsString();

    assertThat(body).doesNotContain(PASSWORD, "argon2", "password");
  }

  @Test
  void normalizesTheUsernameToLowercase() {
    String username = uniqueUsername();

    assertThat(register(username.toUpperCase(Locale.ROOT), PASSWORD))
        .hasStatus(HttpStatus.CREATED)
        .bodyJson()
        .extractingPath("$.username")
        .isEqualTo(username);
  }

  @Test
  void takenUsernameIs409RegardlessOfCase() {
    String username = uniqueUsername();
    register(username, PASSWORD);

    MvcTestResult result = register(username.toUpperCase(Locale.ROOT), "another long password");

    assertThat(result)
        .hasStatus(HttpStatus.CONFLICT)
        .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(result).bodyJson().extractingPath("$.type").asString().endsWith("#username-taken");
  }

  @Test
  void malformedUsernameIs400WithoutEchoingIt() throws Exception {
    MvcTestResult result = register("<script>alert(1)</script>", PASSWORD);

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("username");
    assertThat(result.getResponse().getContentAsString()).doesNotContain("script");
  }

  @Test
  void shortPasswordIs400WithoutEchoingIt() throws Exception {
    MvcTestResult result = register(uniqueUsername(), "hunter2");

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("password");
    assertThat(result.getResponse().getContentAsString()).doesNotContain("hunter2");
  }

  @Test
  void missingPasswordIs400() {
    MvcTestResult result =
        mvc.post()
            .uri("/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"" + uniqueUsername() + "\"}")
            .exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("password");
  }

  @Test
  void roleInTheRequestIsRejectedNotIgnored() {
    // Mass assignment: a client must not be able to register itself as an admin (ADR-0013).
    String username = uniqueUsername();

    MvcTestResult result =
        mvc.post()
            .uri("/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "{\"username\":\"%s\",\"password\":\"%s\",\"role\":\"ADMIN\"}"
                    .formatted(username, PASSWORD))
            .exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE username = ?", Integer.class, username))
        .isZero();
  }

  @Test
  void loginReturnsAnAccessTokenForTheUser() throws Exception {
    String username = uniqueUsername();
    String id =
        JsonPath.read(register(username, PASSWORD).getResponse().getContentAsString(), "$.id");

    MvcTestResult result = login(username.toUpperCase(Locale.ROOT), PASSWORD);

    assertThat(result).hasStatus(HttpStatus.OK);
    assertThat(result).bodyJson().extractingPath("$.tokenType").isEqualTo("Bearer");
    assertThat(result).bodyJson().extractingPath("$.expiresIn").isEqualTo(600);
    assertThat(result)
        .bodyJson()
        .extractingPath("$.refreshToken")
        .asString()
        .matches("spl_rt_[A-Za-z0-9_-]{43}");
    assertThat(result).bodyJson().extractingPath("$.refreshExpiresIn").isEqualTo(1800);
    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    Jwt jwt = decoder.decode(token);
    assertThat(jwt.getSubject()).isEqualTo(id);
    assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
    // Clients may log tokens, so they name the user by id only (ADR-0014).
    assertThat(jwt.getClaims().values().toString()).doesNotContain(username);
  }

  @Test
  void loginResponseIsNeverCached() {
    String username = uniqueUsername();
    register(username, PASSWORD);

    assertThat(login(username, PASSWORD))
        .hasStatus(HttpStatus.OK)
        .headers()
        .hasValue(HttpHeaders.CACHE_CONTROL, "no-store");
  }

  @Test
  void everyLoginFailureGetsTheSameAnswer() throws Exception {
    String username = uniqueUsername();
    register(username, PASSWORD);

    // Wrong password, unknown user, and input that could never have been registered.
    List<MvcTestResult> failures =
        List.of(
            login(username, "wrong horse battery"),
            login(uniqueUsername(), PASSWORD),
            login("<script>", PASSWORD),
            login(username, "short"));

    String expected = failures.getFirst().getResponse().getContentAsString();
    for (MvcTestResult failure : failures) {
      assertThat(failure)
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
      assertThat(failure).headers().hasValue(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
      assertThat(failure.getResponse().getContentAsString()).isEqualTo(expected);
    }
    assertThat(failures.getFirst())
        .bodyJson()
        .extractingPath("$.type")
        .asString()
        .endsWith("#invalid-credentials");
    assertThat(expected).doesNotContain(username, "script", "short", "horse");
  }

  @Test
  void loginWithoutAPasswordIs400() {
    MvcTestResult result =
        mvc.post()
            .uri("/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"" + uniqueUsername() + "\"}")
            .exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("password");
  }

  @Test
  void refreshReturnsANewPairForTheSameUser() throws Exception {
    LoggedIn user = auth.newCustomer();

    MvcTestResult result = refresh(user.refreshToken().value());

    assertThat(result).hasStatus(HttpStatus.OK);
    assertThat(result).headers().hasValue(HttpHeaders.CACHE_CONTROL, "no-store");
    assertThat(result).bodyJson().extractingPath("$.tokenType").isEqualTo("Bearer");
    assertThat(result).bodyJson().extractingPath("$.expiresIn").isEqualTo(600);
    assertThat(result).bodyJson().extractingPath("$.refreshExpiresIn").isEqualTo(1800);
    assertThat(refreshTokenIn(result)).isNotEqualTo(user.refreshToken().value());
    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    Jwt jwt = decoder.decode(token);
    assertThat(jwt.getSubject()).isEqualTo(user.id().toString());
    assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
    assertThat(jwt.getClaimAsStringList("amr")).containsExactly("pwd");
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void reusingARefreshTokenEndsTheSessionAndIsLogged(CapturedOutput output) throws Exception {
    LoggedIn user = auth.newCustomer();
    String stolen = user.refreshToken().value();
    String current = refreshTokenIn(refresh(stolen));

    assertThat(refresh(stolen)).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(refresh(current)).hasStatus(HttpStatus.UNAUTHORIZED);

    Map<String, Object> session =
        jdbc.queryForMap("SELECT * FROM refresh_sessions WHERE user_id = ?", user.id());
    assertThat(session).containsEntry("revoke_reason", "REUSE");
    // One warning for the theft, none for the retries that follow it.
    assertThat(output.getOut().lines().filter(line -> line.contains("reuse")))
        .singleElement()
        .asString()
        .contains("WARN", user.id().toString(), session.get("id").toString());
    assertThat(output.getAll()).doesNotContain(stolen, current);
  }

  @Test
  void everyRefreshFailureGetsTheSameAnswer() throws Exception {
    String idle = auth.newCustomer().refreshToken().value();
    clock.advance(Duration.ofMinutes(31));
    String used = auth.newCustomer().refreshToken().value();
    String revoked = refreshTokenIn(refresh(used));

    List<MvcTestResult> failures =
        List.of(
            refresh(idle),
            refresh(used),
            refresh(revoked),
            refresh(RefreshToken.random().value()),
            refresh("<script>"),
            refresh(""));

    String expected = failures.getFirst().getResponse().getContentAsString();
    for (MvcTestResult failure : failures) {
      assertThat(failure)
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
      assertThat(failure).headers().hasValue(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
      assertThat(failure.getResponse().getContentAsString()).isEqualTo(expected);
    }
    assertThat(failures.getFirst())
        .bodyJson()
        .extractingPath("$.type")
        .asString()
        .endsWith("#invalid-refresh-token");
    assertThat(expected).doesNotContain("spl_rt_", "script");
  }

  @Test
  void refreshWithoutATokenIs400() {
    MvcTestResult result =
        mvc.post()
            .uri("/auth/refresh")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}")
            .exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("refreshToken");
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void logoutEndsTheSessionWithoutLookingLikeTheft(CapturedOutput output) throws Exception {
    LoggedIn user = auth.newCustomer();
    String used = user.refreshToken().value();
    String current = refreshTokenIn(refresh(used));

    assertThat(logout(current)).hasStatus(HttpStatus.NO_CONTENT).body().isEmpty();

    assertThat(refresh(current)).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(refresh(used)).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(revokeReasons(user)).containsExactly("LOGOUT");
    assertThat(output.getAll()).doesNotContain("reuse", used, current);
  }

  @Test
  void logoutAnswersTheSameForEveryToken() throws Exception {
    String used = auth.newCustomer().refreshToken().value();
    String current = refreshTokenIn(refresh(used));

    // In use, already logged out, used, never issued, and never possible. None may be told apart,
    // or logout would tell a thief which stolen tokens are worth keeping (ADR-0016).
    for (String token :
        List.of(current, current, used, RefreshToken.random().value(), "<script>", "")) {
      assertThat(logout(token)).hasStatus(HttpStatus.NO_CONTENT).body().isEmpty();
    }
  }

  @Test
  void logoutWithoutATokenIs400() {
    MvcTestResult result =
        mvc.post()
            .uri("/auth/logout")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}")
            .exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("refreshToken");
  }

  @Test
  void logoutAllEndsEverySessionOfTheCallerOnly() throws Exception {
    LoggedIn user = auth.newCustomer();
    String secondDevice = refreshTokenIn(login(user.username(), AuthFixture.PASSWORD));
    LoggedIn someoneElse = auth.newCustomer();

    assertThat(logoutAll(user.authorization())).hasStatus(HttpStatus.NO_CONTENT).body().isEmpty();

    assertThat(refresh(user.refreshToken().value())).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(refresh(secondDevice)).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(revokeReasons(user)).containsExactly("LOGOUT_ALL", "LOGOUT_ALL");
    assertThat(refresh(someoneElse.refreshToken().value())).hasStatus(HttpStatus.OK);
  }

  @Test
  void adminsCanLogOutEverywhereToo() {
    LoggedIn admin = auth.newAdmin();

    assertThat(logoutAll(admin.authorization())).hasStatus(HttpStatus.NO_CONTENT);

    assertThat(refresh(admin.refreshToken().value())).hasStatus(HttpStatus.UNAUTHORIZED);
  }

  private MvcTestResult refresh(String refreshToken) {
    return postToken("/auth/refresh", refreshToken);
  }

  private MvcTestResult logout(String refreshToken) {
    return postToken("/auth/logout", refreshToken);
  }

  private MvcTestResult postToken(String path, String refreshToken) {
    return mvc.post()
        .uri(path)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"refreshToken\":\"" + refreshToken + "\"}")
        .exchange();
  }

  private MvcTestResult logoutAll(String authorization) {
    return mvc.post()
        .uri("/auth/logout-all")
        .header(HttpHeaders.AUTHORIZATION, authorization)
        .exchange();
  }

  private List<String> revokeReasons(LoggedIn user) {
    return jdbc.queryForList(
        "SELECT revoke_reason FROM refresh_sessions WHERE user_id = ?", String.class, user.id());
  }

  private static String refreshTokenIn(MvcTestResult result) throws Exception {
    return JsonPath.read(result.getResponse().getContentAsString(), "$.refreshToken");
  }

  private MvcTestResult login(String username, String password) {
    return mvc.post()
        .uri("/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password))
        .exchange();
  }

  private MvcTestResult register(String username, String password) {
    return mvc.post()
        .uri("/auth/register")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password))
        .exchange();
  }

  // Tests share one database, so every test registers its own name.
  private static String uniqueUsername() {
    return "user-" + UUID.randomUUID().toString().substring(0, 13);
  }
}

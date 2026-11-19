package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.DeviceCode;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.Grant;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort.Tokens;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Login por dispositivo de la cuenta de ChatGPT: consentimiento, handle
 * sellado, estados pendiente/conectado y errores traducidos sin texto del
 * proveedor. */
class ChatGptCodexLoginServiceTest {
  private static final String CONSENT = "byok-v1";
  private static final String STATE_KEY = "test-only-login-state";
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC);

  private final FakeAuth auth = new FakeAuth();
  private final StudentAssistantKeyService keys = mock(StudentAssistantKeyService.class);
  private final StudentKeyCatalog catalog = new StudentKeyCatalog("openai,chatgpt-codex", CONSENT,
      FakeByokModels.openAiAndGemini().with("chatgpt-codex", "chatgpt-codex", null, RetentionClass.FORCED_NO_STORE),
      false, StudentKeySettingsFixtures.allOn());
  private final CodexLoginStateSealer sealer = new CodexLoginStateSealer(new ObjectMapper(), STATE_KEY);

  private ChatGptCodexLoginService service;

  @BeforeEach
  void setUp() {
    OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORGANIZATION);
    service = new ChatGptCodexLoginService(catalog, organizations, auth, sealer, keys, CLOCK);
  }

  @Test
  void startRequiresTheCurrentConsent() {
    assertThatThrownBy(() -> service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, false)))
        .isInstanceOfSatisfying(StudentKeyException.class,
            failure -> assertThat(failure.reason()).isEqualTo(StudentKeyException.CONSENT_REQUIRED));
    assertThat(auth.deviceRequests).isZero();
  }

  @Test
  void startCallsTheDeviceAuthorizationAndSealsTheState() {
    var result = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));

    assertThat(auth.deviceRequests).isEqualTo(1);
    assertThat(result.userCode()).isEqualTo("ABCD-1234");
    assertThat(result.verificationUri()).isEqualTo("https://auth.example/codex/device");
    assertThat(result.intervalSeconds()).isEqualTo(5);
    var state = sealer.open(result.loginHandle());
    assertThat(state.studentId()).isEqualTo(STUDENT);
    assertThat(state.organizationId()).isEqualTo(ORGANIZATION);
    assertThat(state.consentVersion()).isEqualTo(CONSENT);
    assertThat(state.userCode()).isEqualTo("ABCD-1234");
  }

  @Test
  void pollReturnsPendingWhileTheStudentHasNotAuthorized() {
    var started = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));

    var result = service.poll(STUDENT, started.loginHandle());

    assertThat(result.status()).isEqualTo(ChatGptCodexLoginService.PENDING);
    assertThat(result.key()).isNull();
    verify(keys, never()).saveConnected(any(), any());
  }

  @Test
  void pollStoresTheConnectedKeyWithFourSecretsAndThePlanMask() {
    var started = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));
    auth.grant = Optional.of(new Grant("auth-code", "verifier"));
    auth.tokens = new Tokens("access-new", "refresh-new", "account-1", "plus", 600);
    StoredKey stored = storedKey();
    when(keys.saveConnected(eq(STUDENT), any())).thenReturn(stored);

    var result = service.poll(STUDENT, started.loginHandle());

    assertThat(result.status()).isEqualTo(ChatGptCodexLoginService.CONNECTED);
    assertThat(result.key()).isSameAs(stored);
    var captured = ArgumentCaptor.forClass(StudentAssistantKeyService.ConnectedKey.class);
    verify(keys).saveConnected(eq(STUDENT), captured.capture());
    assertThat(captured.getValue().provider()).isEqualTo("chatgpt-codex");
    assertThat(captured.getValue().mask()).isEqualTo("ChatGPT · plus");
    assertThat(captured.getValue().consentVersion()).isEqualTo(CONSENT);
    assertThat(captured.getValue().secrets())
        .containsEntry(ChatGptCodexTokenRefresher.ACCESS_TOKEN, "access-new")
        .containsEntry(ChatGptCodexTokenRefresher.REFRESH_TOKEN, "refresh-new")
        .containsEntry(ChatGptCodexTokenRefresher.ACCOUNT_ID, "account-1")
        .containsKey(ChatGptCodexTokenRefresher.EXPIRES_AT);
  }

  @Test
  void anExpiredHandleIsGone() {
    String handle = handle(Instant.now(CLOCK).minusSeconds(1));

    assertThatThrownBy(() -> service.poll(STUDENT, handle))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(410));
  }

  @Test
  void anAlteredHandleIsGone() {
    String handle = handle(Instant.now(CLOCK).plusSeconds(600));
    String altered = handle.substring(0, handle.length() - 1) + (handle.endsWith("A") ? "B" : "A");

    assertThatThrownBy(() -> service.poll(STUDENT, altered))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(410));
  }

  @Test
  void aHandleFromAnotherStudentIsGone() {
    String handle = sealer.seal(new CodexLoginStateSealer.LoginState("device", "CODE", UUID.randomUUID(),
        ORGANIZATION, CONSENT, Instant.now(CLOCK).plusSeconds(600)));

    assertThatThrownBy(() -> service.poll(STUDENT, handle))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(410));
  }

  @Test
  void aProviderFailureIsReportedAsBadGatewayWithoutItsText() {
    var started = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));
    auth.failure = new ProviderException("PROVIDER_HTTP_500", "detalle interno del proveedor", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));

    assertThatThrownBy(() -> service.poll(STUDENT, started.loginHandle()))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo(CatalogCodes.BAD_GATEWAY);
          assertThat(failure.getMessage()).doesNotContain("detalle interno del proveedor");
        });
  }

  @Test
  void aHandleAlreadyUsedToConnectIsGoneOnTheNextPoll() {
    var started = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));
    auth.grant = Optional.of(new Grant("auth-code", "verifier"));
    when(keys.saveConnected(eq(STUDENT), any())).thenReturn(storedKey());
    service.poll(STUDENT, started.loginHandle());

    assertThatThrownBy(() -> service.poll(STUDENT, started.loginHandle()))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(410));
    verify(keys).saveConnected(eq(STUDENT), any());
  }

  @Test
  void aFailedExchangeLeavesTheHandleUsableForARetry() {
    var started = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));
    auth.grant = Optional.of(new Grant("auth-code", "verifier"));
    auth.exchangeFailure = new ProviderException("PROVIDER_HTTP_500", "detalle interno", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
    assertThatThrownBy(() -> service.poll(STUDENT, started.loginHandle()))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo(CatalogCodes.BAD_GATEWAY));
    auth.exchangeFailure = null;
    when(keys.saveConnected(eq(STUDENT), any())).thenReturn(storedKey());

    assertThat(service.poll(STUDENT, started.loginHandle()).status()).isEqualTo(ChatGptCodexLoginService.CONNECTED);
  }

  @Test
  void anAttemptTheProviderReportsAsExpiredIsGone() {
    var started = service.start(STUDENT, new ChatGptCodexLoginService.Consent(CONSENT, true));
    auth.failure = new ProviderException(ChatGptCodexAuthPort.AUTHORIZATION_EXPIRED, "venció", null,
        ProviderFailure.http(404));

    assertThatThrownBy(() -> service.poll(STUDENT, started.loginHandle()))
        .isInstanceOfSatisfying(CodedException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(410));
  }

  private String handle(Instant expiresAt) {
    return sealer.seal(new CodexLoginStateSealer.LoginState("device", "CODE", STUDENT, ORGANIZATION, CONSENT,
        expiresAt));
  }

  private static StoredKey storedKey() {
    Instant now = Instant.now(CLOCK);
    return new StoredKey(UUID.randomUUID(), ORGANIZATION, STUDENT, "chatgpt-codex", UUID.randomUUID(), "ACTIVE",
        null, null, CONSENT, now, now, now, now, "ChatGPT · plus", 1, 0, 1, null);
  }

  /** Cliente falso, sin red. */
  private static final class FakeAuth implements ChatGptCodexAuthPort {
    private int deviceRequests;
    private Optional<Grant> grant = Optional.empty();
    private Tokens tokens = new Tokens("access", "refresh", "account", "plus", 600);
    private ProviderException failure;
    private ProviderException exchangeFailure;

    @Override
    public DeviceCode requestDeviceCode() {
      deviceRequests++;
      return new DeviceCode("device", "ABCD-1234", "https://auth.example/codex/device", 5,
          Instant.now(CLOCK).plusSeconds(900));
    }

    @Override
    public Optional<Grant> pollAuthorization(String deviceAuthId, String userCode) {
      if (failure != null) {
        throw failure;
      }
      return grant;
    }

    @Override
    public Tokens exchangeAuthorization(String authorizationCode, String codeVerifier) {
      if (failure != null) {
        throw failure;
      }
      if (exchangeFailure != null) {
        throw exchangeFailure;
      }
      return tokens;
    }

    @Override
    public Tokens refresh(String refreshToken) {
      return tokens;
    }
  }
}

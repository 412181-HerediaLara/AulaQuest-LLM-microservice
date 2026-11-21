package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentEndpointCheckPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** La prueba de la key y su formato dependen del proveedor que el ADMIN habilitó, no de una lista fija. */
class StudentAssistantKeyServiceProbeTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final String GROQ_URL = "https://api.groq.com/openai/v1";
  private static final String MISTRAL_URL = "https://api.mistral.ai/v1";

  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final ProviderCredentialAdminService connection = mock(ProviderCredentialAdminService.class);
  private final StudentEndpointCheckPort endpoints = mock(StudentEndpointCheckPort.class);
  private final StudentKeySettingsService settings = StudentKeySettingsFixtures.allOn();
  private StudentAssistantKeyService service;

  @BeforeEach
  void wire() {
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    when(keys.consumeAction(eq(ORG), eq(STUDENT), anyString(), any(), anyInt())).thenReturn(true);
    var chat = new ByokModelPort.Policy(RetentionClass.UNKNOWN, false, null, null, ByokModelPort.PROBE_CHAT_1_TOKEN);
    var models = FakeByokModels.openAiAndGemini()
        .with("api-groq-com", "openai-compatible", GROQ_URL, chat)
        .with("api-mistral-ai", "openai-compatible", MISTRAL_URL, RetentionClass.UNKNOWN);
    var catalog = new StudentKeyCatalog("", "byok-v1", models, false, settings);
    var dependencies = new StudentAssistantKeyService.Dependencies(catalog, keys, mock(ProviderCredentialPort.class), null, connection, null,
        null, organizations, null, Clock.fixed(Instant.parse("2026-11-16T12:00:00Z"), ZoneOffset.UTC), endpoints,
        settings);
    service = new StudentAssistantKeyService(dependencies, mock(PlatformTransactionManager.class), 10, 5);
    when(connection.testConnection(anyString(), any(), any())).thenReturn(new ConnectionResult(7, List.of()));
    when(connection.testChat(anyString(), any(), any(), anyString())).thenReturn(new ConnectionResult(9, List.of()));
  }

  @Test
  void rejectedDestinationNeverReceivesTheKey() {
    org.mockito.Mockito.doThrow(new ProviderException("STUDENT_ENDPOINT_NOT_ALLOWED", "denied", null,
        ProviderFailure.of(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.INVALID_CONFIGURATION)))
        .when(endpoints).requireStudentEndpoint(anyString(), any());
    assertThatThrownBy(() -> service.testNew(STUDENT, "api-mistral-ai", "mistral-key-without-known-prefix"))
        .isInstanceOfSatisfying(StudentKeyException.class,
            failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_FAILED"));
    verify(connection, never()).testConnection(anyString(), any(), any());
    verify(connection, never()).testChat(anyString(), any(), any(), anyString());
  }

  @Test
  void aHostWithModelsIsProbedWithGetModelsAndWithTheUrlOfTheAdminDeployment() {
    assertThat(service.testNew(STUDENT, "api-mistral-ai", "mistral-key-without-known-prefix")).isEqualTo(7);

    verify(connection).testConnection(eq("openai-compatible"), eq(Map.of("baseUrl", MISTRAL_URL)),
        eq(Map.of("apiKey", "mistral-key-without-known-prefix")));
    verify(connection, never()).testChat(anyString(), any(), any(), anyString());
  }

  @Test
  void aHostMarkedWithChatProbeIsProbedWithOneTokenOfTheMarkedModel() {
    assertThat(service.testNew(STUDENT, "api-groq-com", "gsk_" + "x".repeat(30))).isEqualTo(9);

    verify(connection).testChat(eq("openai-compatible"), eq(Map.of("baseUrl", GROQ_URL)), any(),
        eq("api-groq-com-model"));
    verify(connection, never()).testConnection(anyString(), any(), any());
  }

  @Test
  void aProviderRejectionOfTheProbeIsAnInvalidKeyWithoutTheProviderText() {
    when(connection.testChat(anyString(), any(), any(), anyString())).thenThrow(
        new ProviderException("PROVIDER_HTTP_401", "secret provider text", null, ProviderFailure.http(401)));

    assertThatThrownBy(() -> service.testNew(STUDENT, "api-groq-com", "gsk_" + "x".repeat(30)))
        .isInstanceOfSatisfying(StudentKeyException.class, failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_INVALID");
          assertThat(failure.getMessage()).doesNotContain("secret provider text");
        });
  }

  @Test
  void theFormatIsOnlyValidatedForKnownProvidersAndANewGeminiFormatIsNotRejected() {
    assertThatThrownBy(() -> service.testNew(STUDENT, "openai", "not-an-openai-key-at-all"))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.errors()).extracting(error -> error.get("code"))
                .contains(StudentAssistantKeyService.KEY_FORMAT));
    assertThatThrownBy(() -> service.testNew(STUDENT, "api-mistral-ai", "short"))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.errors()).extracting(error -> error.get("code"))
                .contains(StudentAssistantKeyService.KEY_LENGTH));
    assertThat(service.testNew(STUDENT, "api-mistral-ai", "AQ.Ab8RN6-new-format-key")).isEqualTo(7);
  }

  @Test
  void geminiIsNotOfferedByDefaultAndAnUnknownProviderIsNotFound() {
    assertThatThrownBy(() -> service.testNew(STUDENT, "gemini", "AQ.new-format-gemini-key"))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.testNew(STUDENT, "api-evil-example", "whatever-key-value"))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void theOverviewListsEveryKeyEvenOfAProviderThatIsNoLongerOfferedAndTheStudentCanDeleteIt() {
    var stale = new StoredKey(UUID.randomUUID(), ORG, STUDENT, "api-gone-example", UUID.randomUUID(), "ACTIVE", null,
        null, "byok-v1", Instant.EPOCH, Instant.EPOCH, null, null, "mask", 1, 0, 1, null);
    when(keys.list(ORG, STUDENT)).thenReturn(List.of(stale));
    when(keys.find(ORG, STUDENT, "api-gone-example")).thenReturn(Optional.of(stale));

    var overview = service.overview(STUDENT);

    assertThat(overview.keys()).containsExactly(stale);
    assertThat(overview.admitted()).extracting(StudentKeyProvider::id)
        .containsExactly("openai", "api-groq-com", "api-mistral-ai");
    service.remove(STUDENT, " API-gone-example ");
    verify(keys).delete(stale.id());
  }

  @Test
  void overviewReportsStudentKeysEnabled() {
    when(keys.list(ORG, STUDENT)).thenReturn(List.of());

    when(settings.studentKeysOn(ORG)).thenReturn(true);
    assertThat(service.overview(STUDENT).studentKeysEnabled()).isTrue();

    when(settings.studentKeysOn(ORG)).thenReturn(false);
    assertThat(service.overview(STUDENT).studentKeysEnabled()).isFalse();
  }
}

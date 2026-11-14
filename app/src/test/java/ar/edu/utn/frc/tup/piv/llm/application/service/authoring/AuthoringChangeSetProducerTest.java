package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthoringChangeSetProducerTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final AuthoringHashes hashes = new AuthoringHashes(mapper);
  private final ChangeSetJsonReader reader = new ChangeSetJsonReader(mapper);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final CourseBudgetGate budget = mock(CourseBudgetGate.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final UUID id = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final SnapshotFile file = new SnapshotFile("README.md", "# Hola\n",
      hashes.sha256("# Hola\n"));
  private AuthoringRequest request;
  private AuthoringChangeSetProducer producer;

  @BeforeEach
  void setUp() {
    request = new AuthoringRequest(
        id, cohort, challenge, UUID.randomUUID(), "key", "payload", "base",
        hashes.manifestSha256(List.of(file)), "Agregá validaciones", List.of(file),
        AuthoringStatus.GENERATING, 1, Instant.now(), Instant.now(), Instant.now(),
        UUID.randomUUID(), "req-1", "trace", null, Instant.now(), Instant.now(), null);
    producer = new AuthoringChangeSetProducer(models, budget, reader, mapper, hashes, guard);
  }

  @Test
  void aCourseWithoutAiFailsBeforeCallingTheProvider() {
    CourseAiGuard guard = mock(CourseAiGuard.class);
    doThrow(new CourseAiDisabledException(cohort, AiCallDomain.AUTHORING))
        .when(guard)
        .requireAi(cohort, AiCallDomain.AUTHORING);
    var gated =
        new AuthoringChangeSetProducer(models, budget, reader, mapper, hashes, guard);

    assertThatThrownBy(() -> gated.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("AI_DISABLED");
          assertThat(failure.retryable()).isFalse();
        });
    verifyNoInteractions(models);
  }

  // La bolsa del curso es de las keys de la plataforma: la key personal del docente no la usa.
  @Test
  void aSpentCourseBudgetStillProducesWithTheTeachersPersonalKey() {
    when(budget.exhausted(cohort)).thenReturn(true);
    when(models.invokeWithPersonalKeyOnly(any(), anyString(), anyString(), any()))
        .thenReturn(Optional.of(new ModelInvocationResult(
            validJson(), "fake", "teacher-model", 10, 20, UUID.randomUUID())));

    var produced = producer.produce(request, Duration.ofSeconds(5));

    assertThat(produced.changeSet().requestId()).isEqualTo(id);
    verify(models, never()).invoke(any(), anyString(), anyString(), any());
  }

  @Test
  void budgetExhaustedFailsBeforeCallingTheProvider() {
    when(budget.exhausted(cohort)).thenReturn(true);

    assertThatThrownBy(() -> producer.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("BUDGET_EXHAUSTED");
          assertThat(failure.retryable()).isFalse();
        });
    // Solo la key personal podía servir; el modelo del sistema nunca se llama.
    verify(models, never()).invoke(any(), anyString(), anyString(), any());
  }

  @Test
  void aValidJsonResponseIsValidatedAndReturned() {
    when(budget.exhausted(cohort)).thenReturn(false);
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenReturn(new ModelInvocationResult(
            validJson(), "fake", "fake-authoring", 10, 20, UUID.randomUUID()));

    var produced = producer.produce(request, Duration.ofSeconds(5));

    assertThat(produced.changeSet().requestId()).isEqualTo(id);
    assertThat(produced.contentJson()).contains("\"schema_version\":1");
    assertThat(produced.contentSha256()).hasSize(64);
  }

  @Test
  void missingDeploymentFailsSafelyWithoutRetry() {
    when(budget.exhausted(cohort)).thenReturn(false);
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenThrow(new IllegalStateException("The authoring function has no assigned model"));

    assertThatThrownBy(() -> producer.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("DEPLOYMENT_UNAVAILABLE");
          assertThat(failure.retryable()).isFalse();
        });
  }

  @Test
  void aFencedChangeSetIsAccepted() {
    when(budget.exhausted(cohort)).thenReturn(false);
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenReturn(new ModelInvocationResult("```json\n" + validJson() + "\n```", "fake", "m"));

    assertThat(producer.produce(request, Duration.ofSeconds(5)).changeSet().requestId())
        .isEqualTo(id);
  }

  @Test
  void invalidJsonIsRetryableAndCarriesARawExcerpt() {
    when(budget.exhausted(cohort)).thenReturn(false);
    String raw = "I cannot do that. " + "x".repeat(1000) + " THE-END";
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenReturn(new ModelInvocationResult(raw, "fake", "m"));

    assertThatThrownBy(() -> producer.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("INVALID_CHANGE_SET");
          assertThat(failure.retryable()).isTrue();
          assertThat(failure.detailSafe())
              .contains("raw_length=" + raw.length(), "head=[I cannot do that.", "THE-END]");
        });
  }

  @Test
  void aLengthCutIsReportedAsTruncatedAndRetryable() {
    when(budget.exhausted(cohort)).thenReturn(false);
    String cut = validJson().substring(0, validJson().length() - 10);
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenReturn(new ModelInvocationResult(cut, "fake", "m")
            .withCompletion(new ModelInvocationResult.Completion(
                ModelRun.FinishReason.LENGTH, null)));

    assertThatThrownBy(() -> producer.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("OUTPUT_TRUNCATED");
          assertThat(failure.retryable()).isTrue();
        });
  }

  @Test
  void theExcerptRedactsSecrets() {
    assertThat(AuthoringChangeSetProducer.excerpt("api_key = \"sk-abcdefghijklmnopqrstuvwxyz\""))
        .doesNotContain("sk-abcdefghijkl");
  }

  @Test
  void provider4xxIsADefinitiveRejection() {
    when(budget.exhausted(cohort)).thenReturn(false);
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_400", "rechazado"));

    assertThatThrownBy(() -> producer.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("PROVIDER_REJECTED");
          assertThat(failure.retryable()).isFalse();
        });
  }

  @Test
  void timeoutsAreRetryable() {
    when(budget.exhausted(cohort)).thenReturn(false);
    when(models.invoke(any(), anyString(), anyString(), any()))
        .thenThrow(new ModelTimeoutException("timeout"));

    assertThatThrownBy(() -> producer.produce(request, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(AuthoringFailureException.class, failure -> {
          assertThat(failure.code()).isEqualTo("PROVIDER_TIMEOUT");
          assertThat(failure.retryable()).isTrue();
        });
  }

  private String validJson() {
    return reader.write(
        new AuthoringChangeSet(
            1, id, cohort, challenge, "base", request.snapshotSha256(), "Resumen",
            List.of(new AuthoringOperation(
                AuthoringOperationKind.MODIFY, "README.md", file.sha256(), "# Hola 2\n"))));
  }
}

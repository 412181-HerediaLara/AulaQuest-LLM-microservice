package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** TG-706: Retry-After de la cuota diaria del agente calculado con un Clock
 * inyectado, y corte antes del proveedor al agotar la cuota (CA1, CA2). */
class AgentQuotaRetryAfterTest {

  private static final String STUDENT = "s-706";
  private static final int AGENT_DAILY_LIMIT = 20;

  private static QuotaRegistry registryAt(String instant) {
    return new QuotaRegistry(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
  }

  private static QuotaExceededException exhaustAndConsume(QuotaRegistry registry) {
    registry.exhaustQuota(QuotaRegistry.FUNCTION_AGENT, STUDENT);
    try {
      registry.consume(QuotaRegistry.FUNCTION_AGENT, STUDENT);
    } catch (QuotaExceededException ex) {
      return ex;
    }
    throw new AssertionError("Se esperaba QuotaExceededException");
  }

  @Test
  @DisplayName("A las 23:59:30 UTC el Retry-After es 30 segundos")
  void retryAfterIsThirtySecondsBeforeMidnight() {
    QuotaExceededException ex = exhaustAndConsume(registryAt("2026-09-27T23:59:30Z"));

    assertThat(ex.getRetryAfterSeconds()).isEqualTo(30L);
    assertThat(ex.getFunctionKey()).isEqualTo(QuotaRegistry.FUNCTION_AGENT);
    assertThat(ex.getMessage())
        .isEqualTo("Agotaste las consultas diarias del agente. Podés reintentar en 30 segundos.");
  }

  @Test
  @DisplayName("A las 00:00:00 UTC el Retry-After es 86400 segundos (día completo)")
  void retryAfterIsFullDayAtMidnight() {
    QuotaExceededException ex = exhaustAndConsume(registryAt("2026-09-27T00:00:00Z"));

    assertThat(ex.getRetryAfterSeconds()).isEqualTo(86_400L).isPositive();
  }

  @Test
  @DisplayName("La consulta 21 al agente da 429 y el proveedor no recibe esa llamada")
  void twentyFirstMentionIsRejectedWithoutCallingProvider() {
    RagQueryService ragQueryService = mock(RagQueryService.class);
    ModelInvocationService modelInvocationService = mock(ModelInvocationService.class);
    ModerationDecisionUseCase moderation = mock(ModerationDecisionUseCase.class);
    RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
    when(guardrail.validate(anyString(), anyString()))
        .thenReturn(RagQueryGuardrail.ValidationResult.ok());
    DocumentChunk chunk =
        DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Apunte", 1, 1, "Un puntero guarda una dirección.")
            .conSimilitud(0.9);
    when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenReturn(List.of(chunk));
    when(modelInvocationService.invokeWithActor(any(), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("Respuesta", "tok", "model-v1"));
    when(moderation.decide(any()))
        .thenReturn(ModerationDecision.allow("msg", "CLEAN", "mock", 5, "h"));

    AgentMentionService service =
        new AgentMentionService(
            ragQueryService,
            modelInvocationService,
            moderation,
            registryAt("2026-09-27T12:00:00Z"),
            new AgentSelfMentionSanitizer(),
            guardrail);
    CallerIdentity actor = new CallerIdentity("chat-service", UUID.randomUUID(), "req", "trace");
    String cohort = UUID.randomUUID().toString();

    for (int i = 0; i < AGENT_DAILY_LIMIT; i++) {
      assertThat(service.processMention(request(cohort, i), actor)).isPresent();
    }
    verify(modelInvocationService, times(AGENT_DAILY_LIMIT))
        .invokeWithActor(any(), anyString(), anyString(), any(), any());
    clearInvocations(modelInvocationService, ragQueryService);

    assertThatThrownBy(() -> service.processMention(request(cohort, AGENT_DAILY_LIMIT), actor))
        .isInstanceOfSatisfying(
            QuotaExceededException.class,
            ex -> {
              assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
              assertThat(ex.getRetryAfterSeconds()).isEqualTo(43_200L);
            });
    verify(modelInvocationService, never()).invokeWithActor(any(), anyString(), anyString(), any(), any());
    verify(ragQueryService, never()).queryCohortContext(any(), anyString(), anyInt());
  }

  private static AgentMentionService.Request request(String cohort, int n) {
    return new AgentMentionService.Request(
        "msg-" + n, cohort, "thread-706", "student", STUDENT, "¿qué es un puntero? " + n);
  }
}

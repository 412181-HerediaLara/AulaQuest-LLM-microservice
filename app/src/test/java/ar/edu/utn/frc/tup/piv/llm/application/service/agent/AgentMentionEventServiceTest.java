package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionEventService.Status;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AgentMentionEventServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID SENDER = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("tema-11-chat", SENDER, "req-1", null);

  private final AgentMentionService agent = mock(AgentMentionService.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final AgentEnablementService enablement = mock(AgentEnablementService.class);
  private final MentionLoopCircuitBreaker breaker = mock(MentionLoopCircuitBreaker.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final AgentMentionMetrics metrics = new AgentMentionMetrics(meters);
  private final AgentMentionEventService service =
      new AgentMentionEventService(agent, guard, enablement, breaker, metrics);

  private static AgentMentionService.Request request(String role) {
    return new AgentMentionService.Request(UUID.randomUUID().toString(), COURSE.toString(), "channel-1", role,
        SENDER.toString(), "@agente ¿qué es la recursión?",
        new MentionContext(MentionSource.CHAT_EVENT, MentionContext.COURSE_CHANNEL, "channel-1", "msg-1",
            MentionContext.Background.EMPTY));
  }

  @BeforeEach
  void openEverything() {
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablement.mentionsEnabled(COURSE)).thenReturn(true);
    when(breaker.evaluateMention("channel-1")).thenReturn(new MentionLoopCircuitBreaker.EvaluationResult(true, false, false, 1, "channel-1"));
    when(agent.storedResult(any(), any())).thenReturn(Optional.empty());
  }

  @Test
  void anAnswerComesBackWithItsSources() {
    var citation = new AgentMentionService.Citation(UUID.randomUUID(), "Apunte", 2, 4, "texto");
    when(agent.processMention(any(), eq(ACTOR))).thenReturn(Optional.of(
        new AgentMentionService.Response("Es una función que se llama a sí misma.", List.of(citation),
            AgentMentionService.STATUS_OK)));

    var resolution = service.resolve(request("student"), ACTOR);

    assertThat(resolution.status()).isEqualTo(Status.ANSWERED);
    assertThat(resolution.replyText()).startsWith("Es una función");
    assertThat(resolution.citations()).containsExactly(citation);
  }

  @Test
  void anAbstentionKeepsItsTextAndABlockedAnswerDoesNot() {
    when(agent.processMention(any(), any())).thenReturn(Optional.of(new AgentMentionService.Response(
        AgentMentionService.ABSTENTION_MESSAGE, List.of(), AgentMentionService.STATUS_BLOCKED_NO_SOURCE)));
    assertThat(service.resolve(request("teacher"), ACTOR))
        .extracting(AgentMentionEventService.Resolution::status, AgentMentionEventService.Resolution::replyText)
        .containsExactly(Status.NO_SOURCE, AgentMentionService.ABSTENTION_MESSAGE);

    when(agent.processMention(any(), any())).thenReturn(Optional.of(new AgentMentionService.Response(
        AgentMentionService.MODERATION_BLOCKED_MESSAGE, List.of(), AgentMentionService.STATUS_BLOCKED)));
    var blocked = service.resolve(request("student"), ACTOR);
    assertThat(blocked.status()).isEqualTo(Status.BLOCKED);
    assertThat(blocked.replyText()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"bot", "system", ""})
  void aRoleThatIsNotAPersonIsDiscardedWithoutTouchingTheAgent(String role) {
    assertThat(service.resolve(request(role), ACTOR).status()).isEqualTo(Status.DISCARDED);
    verify(agent, never()).processMention(any(), any());
  }

  @Test
  void aCourseWithoutAiOrWithTheAgentOffIsDiscarded() {
    when(guard.allows(COURSE)).thenReturn(false);
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.DISCARDED);

    when(guard.allows(COURSE)).thenReturn(true);
    when(enablement.mentionsEnabled(COURSE)).thenReturn(false);
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.DISCARDED);
    verify(agent, never()).processMention(any(), any());
  }

  @Test
  void aStoredResultIsRepeatedWithoutCountingTowardsTheLoop() {
    when(agent.storedResult(any(), any())).thenReturn(Optional.of(
        new AgentMentionService.Response("ya respondida", List.of(), AgentMentionService.STATUS_OK)));

    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.ANSWERED);
    verify(breaker, never()).evaluateMention(any());
  }

  @Test
  void theLoopBreakerStopsTheMentionAndOnlyTheFirstCutIsLogged() {
    when(breaker.evaluateMention("channel-1")).thenReturn(new MentionLoopCircuitBreaker.EvaluationResult(false, true, true, 4, "channel-1"));
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.LOOP_SUSPECTED);
    verify(agent).logDiscarded(any(), eq(ACTOR), eq(AgentMentionMetrics.Outcome.LOOP_SUSPECTED));

    when(breaker.evaluateMention("channel-1")).thenReturn(new MentionLoopCircuitBreaker.EvaluationResult(false, true, false, 5, "channel-1"));
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.LOOP_SUSPECTED);
  }

  @Test
  void anExhaustedQuotaSaysWhenToTryAgain() {
    org.mockito.Mockito.doThrow(new QuotaExceededException("agent", 120, "cuota")).when(agent).processMention(any(), any());
    var resolution = service.resolve(request("student"), ACTOR);
    assertThat(resolution.status()).isEqualTo(Status.QUOTA_EXCEEDED);
    assertThat(resolution.retryAfterSeconds()).isEqualTo(120L);
    assertThat(resolution.reasonCode()).isEqualTo("quota_exceeded");

    org.mockito.Mockito.doThrow(new QuotaExceededException("agent", 0, "cuota")).when(agent).processMention(any(), any());
    assertThat(service.resolve(request("student"), ACTOR).retryAfterSeconds()).isNull();

    org.mockito.Mockito.doThrow(new StudentBudgetRejected(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, null)).when(agent).processMention(any(), any());
    var exhausted = service.resolve(request("student"), ACTOR);
    assertThat(exhausted.status()).isEqualTo(Status.QUOTA_EXCEEDED);
    assertThat(exhausted.reasonCode()).isEqualTo("ai_balance_exhausted");

    org.mockito.Mockito.doThrow(new StudentBudgetRejected(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, null))
        .when(agent).processMention(any(), any());
    var pricing = service.resolve(request("student"), ACTOR);
    assertThat(pricing.status()).isEqualTo(Status.FAILED);
    assertThat(pricing.reasonCode()).isEqualTo("ai_pricing_unavailable");
  }

  @Test
  void aGuardrailBlocksAndANonMemberIsDiscarded() {
    org.mockito.Mockito.doThrow(new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED, "manipulación")).when(agent).processMention(any(), any());
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.BLOCKED);

    org.mockito.Mockito.doThrow(new CodedException(CatalogCodes.LLM_STUDENT_NOT_ACTIVE, "no es alumno")).when(agent).processMention(any(), any());
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.DISCARDED);
  }

  @Test
  void anythingElseFailsAndIsLoggedAsFailed() {
    org.mockito.Mockito.doThrow(new IllegalStateException("proveedor caído")).when(agent).processMention(any(), any());
    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.FAILED);
    verify(agent).logDiscarded(any(), eq(ACTOR), eq(AgentMentionMetrics.Outcome.FAILED));

    org.mockito.Mockito.doThrow(new StudentBudgetRejected(StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE, null)).when(agent).processMention(any(), any());
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.resolve(request("student"), ACTOR))
        .isInstanceOf(StudentBudgetRejected.class);

    org.mockito.Mockito.doThrow(new CodedException(CatalogCodes.VALIDATION_ERROR, "x")).when(agent).processMention(any(), any());
    org.mockito.Mockito.doThrow(new IllegalStateException("sin base")).when(agent)
        .logDiscarded(any(), any(), eq(AgentMentionMetrics.Outcome.FAILED));
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.resolve(request("student"), ACTOR))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void noResponseFromTheAgentMeansDiscarded() {
    when(agent.processMention(any(), any())).thenReturn(Optional.empty());

    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.DISCARDED);
  }

  @Test
  void aFailureWhileAdmittingTheMentionIsClosedAsFailed() {
    when(enablement.mentionsEnabled(COURSE)).thenThrow(new IllegalStateException("sin base"));

    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.FAILED);
  }

  @Test
  void aFailureIsCountedOnceInTheMetrics() {
    org.mockito.Mockito.doThrow(new IllegalStateException("proveedor caído")).when(agent).processMention(any(), any());

    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.FAILED);
    assertThat(meters.get(AgentMentionMetrics.OUTCOMES)
        .tag(AgentMentionMetrics.OUTCOME_TAG, "failed")
        .tag(AgentMentionMetrics.COURSE_TAG, COURSE.toString())
        .counter().count()).isEqualTo(1.0);
  }

  @Test
  void anUnknownStatusFromTheAgentIsPublishedAsFailed() {
    when(agent.processMention(any(), any())).thenReturn(Optional.of(
        new AgentMentionService.Response("texto", List.of(), "FUERA_DE_CONTRATO")));

    assertThat(service.resolve(request("student"), ACTOR).status()).isEqualTo(Status.FAILED);
  }
}

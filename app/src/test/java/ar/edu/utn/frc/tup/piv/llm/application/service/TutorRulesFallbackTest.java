package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.rules.RulesConcept;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Tutor sin IA como modo degradado: el recorrido real del tutor con el
 * modelo fallando, con el modo encendido y apagado. */
class TutorRulesFallbackTest {
  private static final String CANARY = "PRIVATE_REFERENCE_CANARY_9097";
  private static final String RECURSIVE =
      "public int factorial(int n) { // "
          + CANARY
          + "\n  if (n <= 1) { return 1; }\n  return n * factorial(n - 1);\n}";

  private final CallerIdentity actor =
      new CallerIdentity("practical-challenge-service", UUID.randomUUID(), "req-1", "trace-1");
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final Conversation conversation =
      Conversation.nueva(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Desafío");
  private final List<Message> stored = new ArrayList<>();

  @BeforeEach
  void setUp() {
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenReturn(conversation);
    when(conversations.findById(conversation.id())).thenReturn(Optional.of(conversation));
    when(messages.save(any()))
        .thenAnswer(
            call -> {
              stored.add(call.getArgument(0));
              return call.getArgument(0);
            });
    when(messages.findByConversationId(any())).thenAnswer(call -> List.copyOf(stored));
    when(messages.findRecentByConversationId(any(), org.mockito.ArgumentMatchers.anyInt()))
        .thenAnswer(call -> List.copyOf(stored));
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ModelTimeoutException("sin respuesta"));
  }

  @Test
  void withTheModeOnAFailedModelAnswersWithAQuestionOfTheCatalog() {
    var response = service(true).respond(request("mi función recursiva no termina", "low", null), key(), actor);

    assertThat(response.state()).isEqualTo("completed");
    assertThat(response.message()).isEqualTo(RulesConcept.RECURSION.questions().get(0));
    assertThat(response.source().origin()).isEqualTo("rules");
    assertThat(response.source().incidentReason()).isEqualTo("provider_unavailable");
    Message saved = lastTutorMessage();
    assertThat(saved.origen()).isEqualTo(Message.ORIGEN_REGLAS);
    assertThat(saved.motivoIncidente()).isEqualTo(Message.INCIDENTE_PROVEEDOR_NO_DISPONIBLE);
    assertThat(saved.contenido()).isEqualTo(response.message());
  }

  @Test
  void withTheModeOffTheTutorAnswersExactlyAsBefore() {
    var response = service(false).respond(request("mi función recursiva no termina", "low", null), key(), actor);

    assertThat(response.state()).isEqualTo("unavailable");
    assertThat(response.source().origin()).isEqualTo("unavailable");
    assertThat(response.message()).isEqualTo(TutorUnavailability.studentMessage(TutorUnavailability.Cause.TIMEOUT, "es"));
    assertThat(lastTutorMessage().origen()).isEqualTo(Message.ORIGEN_NO_DISPONIBLE);
  }

  @Test
  void withoutAConceptItFollowsTheScript() {
    var response = service(true).respond(request("no me sale el ejercicio", "low", null), key(), actor);

    assertThat(response.message())
        .isEqualTo("¿Qué tiene que hacer tu programa? Contámelo en una frase.");
  }

  @Test
  void theNextTurnOfTheSameConversationGoesDownOneLevel() {
    var tutor = service(true);
    var first = tutor.respond(request("mi ciclo no para", "low", null), key(), actor);

    var second =
        tutor.respond(requestIn(conversation.id(), "sigue sin parar el ciclo"), key(), actor);

    assertThat(first.message()).isEqualTo(RulesConcept.LOOPS.questions().get(0));
    assertThat(second.message()).isEqualTo(RulesConcept.LOOPS.questions().get(1));
  }

  @Test
  void belowHighRiskAVagueMessageUsesTheReferenceWithoutShowingIt() {
    var response = service(true).respond(request("no me sale", "medium", RECURSIVE), key(), actor);

    assertThat(response.message())
        .isEqualTo(RulesConcept.RECURSION.questions().get(0))
        .doesNotContain(CANARY, "factorial");
    assertThat(stored).allSatisfy(m -> assertThat(m.contenido()).doesNotContain(CANARY));
  }

  @Test
  void inHighRiskTheReferenceDoesNotChangeTheQuestion() {
    var withReference =
        service(true).respond(request("no me sale", "high", RECURSIVE), key(), actor);

    assertThat(withReference.message())
        .isEqualTo("¿Qué tiene que hacer tu programa? Contámelo en una frase.");
  }

  @Test
  void aModelThatAnswersIsNotReplacedByTheRules() {
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("¿Qué valor tiene n?", "fake", "tutor"));

    var response = service(true).respond(request("mi ciclo no para", "low", null), key(), actor);

    assertThat(response.source().origin()).isEqualTo("model");
    assertThat(response.message()).isEqualTo("¿Qué valor tiene n?");
  }

  @Test
  void theRulesAnswerIsStoredForIdempotencyAndAudited() {
    service(true).respond(request("mi ciclo no para", "low", null), key(), actor);

    var payload = ArgumentCaptor.forClass(com.fasterxml.jackson.databind.JsonNode.class);
    verify(idempotency).complete(anyString(), any(), any(), any(), payload.capture());
    assertThat(payload.getValue().path("source").path("origin").asText()).isEqualTo("rules");
    verify(audit, atLeastOnce()).record(anyString(), anyString(), any(), any(), anyString());
  }

  @Test
  void theFallbackStaysOffWhenNoneIsGiven() {
    assertThat(TutorRulesFallback.orDisabled(null).reply("mi ciclo", "low", null, List::of))
        .isEmpty();
  }

  @Test
  void withTheModeOffTheHistoryIsNotReadForTheRules() {
    service(false).respond(request("mi ciclo no para", "low", null), key(), actor);

    verify(messages, never()).findRecentByConversationId(any(), eq(40));
  }

  private Message lastTutorMessage() {
    return stored.stream()
        .filter(m -> Message.ROL_TUTOR.equals(m.rol()))
        .reduce((first, last) -> last)
        .orElseThrow();
  }

  private TutorInteractionService service(boolean rulesOn) {
    return new TutorInteractionService(
        models,
        new TutorInteractionService.Bookkeeping(idempotency, audit, new ObjectMapper()),
        new TutorInteractionService.ConversationStore(conversations, messages),
        new TutorMetrics(),
        2500,
        new TutorInteractionService.Guards(
            new TutorQuotaPolicy(new QuotaRegistry(), 15, true),
            null,
            null,
            new TutorRulesFallback(rulesOn)));
  }

  private TutorInteractionService.Request request(String message, String risk, String reference) {
    return new TutorInteractionService.Request(
        new TutorInteractionService.Request.Identity(
            UUID.randomUUID(), conversation.challengeId(), conversation.courseCohortId(),
            conversation.learnerId()),
        new TutorInteractionService.Request.Content(message, null),
        new TutorInteractionService.Request.Safety(risk, reference));
  }

  private TutorInteractionService.Request requestIn(UUID conversationId, String message) {
    return new TutorInteractionService.Request(
        new TutorInteractionService.Request.Identity(
            UUID.randomUUID(), conversation.challengeId(), conversation.courseCohortId(),
            conversation.learnerId()),
        new TutorInteractionService.Request.Content(message, conversationId),
        new TutorInteractionService.Request.Safety("low", null));
  }

  private static UUID key() {
    return UUID.randomUUID();
  }
}

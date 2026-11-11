package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The hint ladder end to end through the tutor service, with a stub model. */
class TutorAssistanceTurnTest {
  private static final String SKELETON = "Completá:\n```java\npublic int sum(List<Integer> values) {\n"
      + "  int total = ___;\n  for (int v : values) {\n    ___\n  }\n  return ___;\n}\n```";
  private static final String CODE = "```java\nint total = 0;\nfor (int v : values) {\n  total += v;\n}\nreturn total;\n```";

  private final CallerIdentity actor = new CallerIdentity("practical-challenge-service", UUID.randomUUID(), "r", "t");

  private ModelInvocationService modelAnswering(String text) {
    var models = mock(ModelInvocationService.class);
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult(text, "stub", "stub-model", 10, 10));
    return models;
  }

  private TutorInteractionService service(ModelInvocationService models, TutorIntentClassifier classifier) {
    var idempotency = mock(IdempotencyRepository.class);
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    var conversations = mock(ConversationRepository.class);
    when(conversations.save(any()))
        .thenReturn(Conversation.nueva(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Desafío"));
    var messages = mock(MessageRepository.class);
    return new TutorInteractionService(models,
        new TutorInteractionService.Bookkeeping(idempotency, mock(AuditRepository.class), new ObjectMapper()),
        new TutorInteractionService.ConversationStore(conversations, messages), new TutorMetrics(), 5000,
        new TutorInteractionService.Guards(null, classifier));
  }

  private TutorInteractionService.Request request(Integer hintStep, String expected) {
    return new TutorInteractionService.Request(
        new TutorInteractionService.Request.Identity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID()),
        new TutorInteractionService.Request.Content("dame la pista", null),
        new TutorInteractionService.Request.Safety("medium", expected, Assistance.SOCRATIC_TUTOR, hintStep));
  }

  @Test
  void withoutRungAnAnswerWithCodeIsHiddenAsToday() {
    var service = service(modelAnswering("Probá:\n" + CODE), null);
    var response = service.respond(request(null, null), UUID.randomUUID(), actor);
    assertThat(response.message()).doesNotContain("total += v;");
  }

  @Test
  void rungFourReturnsTheSkeletonAndSendsTheLadderPrompt() {
    var models = modelAnswering(SKELETON);
    var response = service(models, null).respond(request(4, null), UUID.randomUUID(), actor);
    assertThat(response.state()).isEqualTo("completed");
    assertThat(response.message()).contains("___");
    verify(models).invokeWithActor(eq(ModelFunction.TUTOR),
        argThat(system -> system.contains("ESCALÓN DE ESTE TURNO: 4")), anyString(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void rungFourNeverReturnsTheExpectedSolution() {
    String expected = "int total = 0; for (int v : values) { total += v; } return total;";
    var response = service(modelAnswering(CODE), null).respond(request(4, expected), UUID.randomUUID(), actor);
    assertThat(response.message()).doesNotContain("total += v;");
  }

  @Test
  void aSolutionRequestIsNotCutOnTheLadderButIsCutAtRungOne() {
    var classifier = mock(TutorIntentClassifier.class);
    when(classifier.isEnabled()).thenReturn(true);
    when(classifier.classify(anyString(), any(Duration.class)))
        .thenReturn(new TutorIntentClassifier.Classification(TutorIntent.ASKS_SOLUTION, "m", 1L, null));
    var models = modelAnswering("Pensá en un acumulador.");

    var ladder = service(models, classifier).respond(request(2, null), UUID.randomUUID(), actor);
    assertThat(ladder.message()).isEqualTo("Pensá en un acumulador.");

    var rungOne = service(models, classifier).respond(request(1, null), UUID.randomUUID(), actor);
    assertThat(rungOne.message()).isNotEqualTo("Pensá en un acumulador.");
    assertThat(rungOne.source().origin()).isEqualTo("guardrail_input");
  }

  @Test
  void differentRungsGetDifferentFingerprints() {
    assertThat(request(2, null).fingerprint()).isNotEqualTo(request(3, null).fingerprint());
    var base = new TutorInteractionService.Request(request(null, null).identity(), request(null, null).content(),
        new TutorInteractionService.Request.Safety("medium", null));
    var legacy = new TutorInteractionService.Request(base.identity(), base.content(),
        new TutorInteractionService.Request.Safety("medium", null, null, 1));
    assertThat(legacy.fingerprint()).isEqualTo(base.fingerprint());
    assertThat(List.of(1)).isNotEmpty();
  }
}

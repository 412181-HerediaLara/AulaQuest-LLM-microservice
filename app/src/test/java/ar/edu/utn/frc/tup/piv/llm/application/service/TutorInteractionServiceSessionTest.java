package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TutorInteractionServiceSessionTest {
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", "trace-1");

  @Test
  void everyTurnOfAConversationCarriesTheSameStableSession() {
    var seen = new ArrayList<String>();
    var models = mock(ModelInvocationService.class);
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
        .thenAnswer(
            invocation -> {
              seen.add(ProviderSessionScope.current());
              return new ModelInvocationResult("pista", "fake", "model");
            });
    var conv = Conversation.nueva(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Desafío");
    var conversations = mock(ConversationRepository.class);
    when(conversations.findById(conv.id())).thenReturn(Optional.of(conv));
    var messages = mock(MessageRepository.class);
    when(messages.findByConversationId(any())).thenReturn(List.of());
    var idempotency = mock(IdempotencyRepository.class);
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    var service =
        new TutorInteractionService(
            models,
            new TutorInteractionService.Bookkeeping(idempotency, mock(AuditRepository.class), new ObjectMapper()),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new TutorMetrics(),
            1000);

    for (int turn = 0; turn < 2; turn++) {
      var response =
          service.respond(
              new TutorInteractionService.Request(
                  new TutorInteractionService.Request.Identity(
                      UUID.randomUUID(), conv.challengeId(), conv.courseCohortId(), conv.learnerId()),
                  new TutorInteractionService.Request.Content("¿me ayudás?", conv.id()),
                  new TutorInteractionService.Request.Safety("low", null)),
              UUID.randomUUID(),
              actor);
      assertThat(response.state()).isEqualTo("completed");
    }

    assertThat(seen).hasSize(2).doesNotContainNull();
    assertThat(seen.get(0)).isEqualTo(seen.get(1));
    assertThat(ProviderSessionScope.current()).isNull();
  }
}

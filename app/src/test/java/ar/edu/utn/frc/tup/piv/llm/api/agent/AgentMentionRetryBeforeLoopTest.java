package ar.edu.utn.frc.tup.piv.llm.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionResponse;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** #6686 (revisión PR #82): el reintento de una mención resuelta se contesta antes del anti-bucle. */
class AgentMentionRetryBeforeLoopTest {

  private final AgentMentionService service = mock(AgentMentionService.class);
  private final AgentMentionController controller = new AgentMentionController(service);

  private static AgentMentionRequest retry() {
    return new AgentMentionRequest(
        "msg-retry", UUID.randomUUID(), "th-retry", "student", "al-1", "@agente ¿qué es una pila?");
  }

  @Test
  @DisplayName("Diez reintentos del mismo message_id en el mismo hilo: todos 200, ninguno 429")
  void retriesOfAResolvedMentionNeverTripTheLoopBreaker() {
    var stored =
        new AgentMentionService.Response(
            "Una pila es LIFO.",
            List.of(new AgentMentionService.Citation("apunte.pdf", 3, "LIFO")),
            AgentMentionService.STATUS_OK);
    when(service.storedResult(any())).thenReturn(Optional.of(stored));

    for (int i = 0; i < 10; i++) {
      var response = controller.handleMention(retry());
      assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
      assertThat(((AgentMentionResponse) response.getBody()).replyText())
          .isEqualTo("Una pila es LIFO.");
    }
    verify(service, never()).processMention(any(), any());
  }

  @Test
  @DisplayName("Sin resultado guardado sigue el camino normal: anti-bucle y servicio")
  void withoutAStoredResultTheMentionIsProcessed() {
    when(service.storedResult(any())).thenReturn(Optional.empty());
    when(service.processMention(any(), any()))
        .thenReturn(
            Optional.of(
                new AgentMentionService.Response("ok", List.of(), AgentMentionService.STATUS_OK)));

    assertThat(controller.handleMention(retry()).getStatusCode()).isEqualTo(HttpStatus.OK);
    verify(service).processMention(any(), any());
  }
}

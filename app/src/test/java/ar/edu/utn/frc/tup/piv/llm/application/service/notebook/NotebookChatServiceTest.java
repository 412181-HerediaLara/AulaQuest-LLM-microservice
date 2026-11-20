package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Limpiar el chat borra los mensajes de la conversación del alumno, la de por
 * defecto sin id, y no toca una conversación ajena. */
class NotebookChatServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID CONVERSATION = UUID.randomUUID();
  private static final UUID RECENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req", null);

  private final AgentChatPort chats = mock(AgentChatPort.class);
  private final NotebookConversationService conversations = mock(NotebookConversationService.class);
  private final NotebookChatService service = new NotebookChatService(chats, conversations);

  @BeforeEach
  void resolvesTheConversation() {
    when(conversations.resolve(COURSE, ACTOR, CONVERSATION)).thenReturn(CONVERSATION);
    when(conversations.resolve(COURSE, ACTOR, null)).thenReturn(RECENT);
  }

  @Test
  void itClearsTheMessagesOfTheConversationOfTheStudent() {
    when(chats.deleteMessages(COURSE, STUDENT, CONVERSATION)).thenReturn(8);
    when(chats.deleteMessages(COURSE, STUDENT, RECENT)).thenReturn(2);

    assertThat(service.clear(COURSE, ACTOR, CONVERSATION)).isEqualTo(8);
    assertThat(service.clear(COURSE, ACTOR, null)).isEqualTo(2);
  }

  @Test
  void aConversationOfSomeoneElseIsNotFoundAndNothingIsDeleted() {
    doThrow(new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Conversación no encontrada"))
        .when(conversations).resolve(COURSE, ACTOR, CONVERSATION);

    assertThatThrownBy(() -> service.clear(COURSE, ACTOR, CONVERSATION)).isInstanceOf(CodedException.class);
    verify(chats, never()).deleteMessages(any(), any(), any());
  }
}

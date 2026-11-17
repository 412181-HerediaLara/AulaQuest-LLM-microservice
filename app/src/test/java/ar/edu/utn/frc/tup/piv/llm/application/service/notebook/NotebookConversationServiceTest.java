package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Las conversaciones del cuaderno son del alumno y del curso: una ajena se trata como inexistente. */
class NotebookConversationServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID ID = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T12:00:00Z");
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req", null);

  private final AgentChatConversationPort port = mock(AgentChatConversationPort.class);
  private final NotebookConversationService service = new NotebookConversationService(port);

  @Test
  void itListsAndCreatesForTheStudentTrimmingTheTitle() {
    var conversation = new Conversation(ID, "Parcial", AT, AT);
    when(port.list(COURSE, STUDENT)).thenReturn(List.of(conversation));
    when(port.create(COURSE, STUDENT, "Parcial")).thenReturn(conversation);

    assertThat(service.list(COURSE, ACTOR)).containsExactly(conversation);
    assertThat(service.create(COURSE, ACTOR, "  Parcial ")).isEqualTo(conversation);
  }

  @Test
  void itRenamesOnlyAnOwnedConversation() {
    var renamed = new Conversation(ID, "Final", AT, AT);
    when(port.rename(ID, COURSE, STUDENT, "Final")).thenReturn(Optional.of(renamed));
    when(port.rename(ID, COURSE, STUDENT, "Otro")).thenReturn(Optional.empty());

    assertThat(service.rename(COURSE, ACTOR, ID, " Final ")).isEqualTo(renamed);
    assertThatThrownBy(() -> service.rename(COURSE, ACTOR, ID, "Otro")).isInstanceOf(CodedException.class)
        .extracting(e -> ((CodedException) e).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND);
  }

  @Test
  void itDeletesOnlyAnOwnedConversation() {
    when(port.delete(ID, COURSE, STUDENT)).thenReturn(true);

    service.delete(COURSE, ACTOR, ID);

    verify(port).delete(ID, COURSE, STUDENT);
    UUID foreign = UUID.randomUUID();
    when(port.delete(foreign, COURSE, STUDENT)).thenReturn(false);
    assertThatThrownBy(() -> service.delete(COURSE, ACTOR, foreign)).isInstanceOf(CodedException.class);
  }

  @Test
  void theDefaultConversationNeedsNoCheckAndAForeignOneIsNotFound() {
    when(port.exists(ID, COURSE, STUDENT)).thenReturn(true);
    UUID foreign = UUID.randomUUID();
    when(port.exists(foreign, COURSE, STUDENT)).thenReturn(false);

    assertThatCode(() -> service.requireOwned(COURSE, ACTOR, null)).doesNotThrowAnyException();
    verify(port, never()).exists(null, COURSE, STUDENT);
    assertThatCode(() -> service.requireOwned(COURSE, ACTOR, ID)).doesNotThrowAnyException();
    assertThatThrownBy(() -> service.requireOwned(COURSE, ACTOR, foreign)).isInstanceOf(CodedException.class);
  }
}

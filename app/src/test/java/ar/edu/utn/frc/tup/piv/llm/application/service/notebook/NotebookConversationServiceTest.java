package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

/** Las conversaciones del cuaderno son del alumno y del curso: una ajena se trata como inexistente,
 * siempre hay al menos una y sin conversación elegida se usa la más reciente. */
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
    verify(port).adoptLoose(ID, new AgentChatConversationPort.Owner(COURSE, STUDENT));
    verify(port, never()).lockOwner(any(), any());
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

  @Test
  void aStudentWithoutConversationsGetsAnEmptyOneWhenListing() {
    var created = new Conversation(ID, NotebookConversationService.NEW_TITLE, AT, AT);
    when(port.list(COURSE, STUDENT)).thenReturn(List.of(), List.of(created));
    when(port.mostRecent(COURSE, STUDENT)).thenReturn(Optional.empty());
    when(port.create(COURSE, STUDENT, NotebookConversationService.NEW_TITLE)).thenReturn(created);

    assertThat(service.list(COURSE, ACTOR)).containsExactly(created);
    verify(port).lockOwner(COURSE, STUDENT);
    // Lo que haya quedado suelto de una versión anterior pasa a la que se acaba de crear.
    verify(port).adoptLoose(ID, new AgentChatConversationPort.Owner(COURSE, STUDENT));
  }

  @Test
  void withoutAChosenConversationItUsesTheMostRecentAndCreatesOneOnlyWhenThereIsNone() {
    var recent = new Conversation(ID, "Repaso", AT, AT);
    when(port.mostRecent(COURSE, STUDENT)).thenReturn(Optional.of(recent));

    assertThat(service.resolve(COURSE, ACTOR, null)).isEqualTo(ID);
    verify(port, never()).create(any(), any(), any());
    verify(port, never()).lockOwner(any(), any());
    verify(port).adoptLoose(ID, new AgentChatConversationPort.Owner(COURSE, STUDENT));

    UUID fresh = UUID.randomUUID();
    when(port.mostRecent(COURSE, STUDENT)).thenReturn(Optional.empty());
    when(port.create(COURSE, STUDENT, NotebookConversationService.NEW_TITLE))
        .thenReturn(new Conversation(fresh, NotebookConversationService.NEW_TITLE, AT, AT));
    assertThat(service.resolve(COURSE, ACTOR, null)).isEqualTo(fresh);
  }

  @Test
  void aChosenConversationIsUsedOnlyWhenItIsTheStudents() {
    UUID foreign = UUID.randomUUID();
    when(port.exists(ID, COURSE, STUDENT)).thenReturn(true);

    assertThat(service.resolve(COURSE, ACTOR, ID)).isEqualTo(ID);
    assertThatThrownBy(() -> service.resolve(COURSE, ACTOR, foreign)).isInstanceOf(CodedException.class);
    verify(port, never()).mostRecent(any(), any());
  }

  @Test
  void deletingTheLastConversationLeavesAnEmptyOneAndDeletingAnotherDoesNot() {
    UUID other = UUID.randomUUID();
    when(port.delete(ID, COURSE, STUDENT)).thenReturn(true);
    when(port.mostRecent(COURSE, STUDENT)).thenReturn(Optional.empty());

    service.delete(COURSE, ACTOR, ID);
    verify(port).create(COURSE, STUDENT, NotebookConversationService.NEW_TITLE);

    when(port.delete(other, COURSE, STUDENT)).thenReturn(true);
    when(port.mostRecent(COURSE, STUDENT)).thenReturn(Optional.of(new Conversation(ID, "Queda", AT, AT)));
    service.delete(COURSE, ACTOR, other);
    verify(port).create(any(), any(), any());
  }

  @Test
  void itPinsAndUnpinsOnlyAnOwnedConversation() {
    var owner = new AgentChatConversationPort.Owner(COURSE, STUDENT);
    var pinned = new Conversation(ID, "Parcial", AT, AT, AT);
    when(port.pin(ID, owner, true)).thenReturn(Optional.of(pinned));
    when(port.pin(ID, owner, false)).thenReturn(Optional.of(new Conversation(ID, "Parcial", AT, AT)));
    UUID foreign = UUID.randomUUID();
    when(port.pin(foreign, owner, true)).thenReturn(Optional.empty());

    assertThat(service.pin(COURSE, ACTOR, ID, true).pinnedAt()).isEqualTo(AT);
    assertThat(service.pin(COURSE, ACTOR, ID, false).pinnedAt()).isNull();
    assertThatThrownBy(() -> service.pin(COURSE, ACTOR, foreign, true)).isInstanceOf(CodedException.class);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Guardar un resumen con el alfiler: toma el texto guardado del mensaje, lo
 * suma como nota Markdown con sus fuentes y recuerda de qué resumen salió. */
class NotebookSummaryServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID MESSAGE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req", null);
  private static final String SUMMARY = "## Microservicios\nUn microservicio es un servicio chico y autónomo.";

  private final AgentChatPort chats = mock(AgentChatPort.class);
  private final NotebookNotePort notes = mock(NotebookNotePort.class);
  private final NotebookNoteService noteService = mock(NotebookNoteService.class);
  private final NotebookSummaryService service = new NotebookSummaryService(chats, notes, noteService);

  private static NotebookSource note(boolean generated) {
    return new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.NOTE, "Microservicios", null,
        NotebookSourceState.QUEUED, null, OffsetDateTime.now(), generated);
  }

  private void agentSaid(String kind) {
    var cited = List.of(new AgentChatPort.Citation(UUID.randomUUID(), "arquitectura.pdf", 3, "x", "course"));
    when(chats.agentMessage(COURSE, STUDENT, MESSAGE)).thenReturn(Optional.of(new AgentChatPort.Message(MESSAGE,
        AgentChatPort.AGENT, SUMMARY, new AgentChatPort.MessageDetails(kind, cited), OffsetDateTime.now(),
        UUID.randomUUID())));
  }

  @BeforeEach
  void setUp() {
    when(notes.findGenerated(any(), any(), any())).thenReturn(Optional.empty());
  }

  @Test
  void aSummaryBecomesAMarkdownNoteWithItsTitleAndSourcesAndIsMarkedGenerated() {
    agentSaid("summary");
    var created = note(false);
    when(noteService.create(eq(COURSE), eq(ACTOR), any())).thenReturn(created);

    var saved = service.saveAsNote(COURSE, ACTOR, MESSAGE, null);

    var draft = ArgumentCaptor.forClass(NotebookNoteService.NoteDraft.class);
    verify(noteService).create(eq(COURSE), eq(ACTOR), draft.capture());
    assertThat(draft.getValue().title()).isEqualTo("Microservicios");
    assertThat(draft.getValue().formatName()).isEqualTo("md");
    assertThat(draft.getValue().content()).isEqualTo(SUMMARY + "\n\n---\nFuentes: arquitectura.pdf (p. 3)");
    verify(notes).markGenerated(created.id(), MESSAGE);
    assertThat(saved.id()).isEqualTo(created.id());
    assertThat(saved.generated()).isTrue();
  }

  @Test
  void aTitleChosenByTheStudentWins() {
    agentSaid("summary");
    when(noteService.create(eq(COURSE), eq(ACTOR), any())).thenReturn(note(true));

    var saved = service.saveAsNote(COURSE, ACTOR, MESSAGE, "  Para el parcial  ");

    var draft = ArgumentCaptor.forClass(NotebookNoteService.NoteDraft.class);
    verify(noteService).create(eq(COURSE), eq(ACTOR), draft.capture());
    assertThat(draft.getValue().title()).isEqualTo("Para el parcial");
    assertThat(saved.generated()).isTrue();
  }

  @Test
  void aSummaryAlreadySavedReturnsItsNoteWithoutCreatingAnother() {
    agentSaid("summary");
    var existing = note(true);
    when(notes.findGenerated(COURSE, STUDENT, MESSAGE)).thenReturn(Optional.of(existing));

    assertThat(service.saveAsNote(COURSE, ACTOR, MESSAGE, null)).isSameAs(existing);
    verify(noteService, never()).create(any(), any(), any());
  }

  @Test
  void theSummaryIsLockedBeforeLookingForItsNoteSoTwoSavesAtOnceDoNotRace() {
    agentSaid("summary");
    when(noteService.create(eq(COURSE), eq(ACTOR), any())).thenReturn(note(true));

    service.saveAsNote(COURSE, ACTOR, MESSAGE, null);

    var order = inOrder(notes);
    order.verify(notes).lockSummary(MESSAGE);
    order.verify(notes).findGenerated(COURSE, STUDENT, MESSAGE);
    order.verify(notes).markGenerated(any(), eq(MESSAGE));
  }

  @Test
  void anAnswerThatIsNotASummaryOrIsNotOfTheStudentDoesNotExist() {
    agentSaid("material");

    assertThatThrownBy(() -> service.saveAsNote(COURSE, ACTOR, MESSAGE, null))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
    assertThatThrownBy(() -> service.saveAsNote(COURSE, ACTOR, UUID.randomUUID(), null))
        .isInstanceOf(CodedException.class);
    verify(noteService, never()).create(any(), any(), any());
    verify(notes, never()).lockSummary(any());
  }
}

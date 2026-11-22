package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NoteFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookNoteService.NoteDraft;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

/** Crear, abrir y editar notas propias: privadas del alumno, con tope, sin
 * duplicados y sin gastar nada. */
class NotebookNoteServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", "00-trace-01");
  private static final String TEXT = "Una pila es una estructura de datos LIFO. ".repeat(5);
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T10:00:00Z");

  private final NotebookNotePort notes = mock(NotebookNotePort.class);
  private final NotebookSourcePort sources = mock(NotebookSourcePort.class);
  private NotebookNoteService service;

  @BeforeEach
  void setUp() {
    var settings = new NotebookSettings(true, true, 2, 1000, 500);
    var bounds = new NotebookCourseBounds(new ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy(
        new ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits(1000, 2),
        new ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule(40,
            ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod.DAILY)),
        new ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits(5000, 50),
        java.util.Map.of(ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod.DAILY, 200,
            ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod.WEEKLY, 1000,
            ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod.MONTHLY, 3000));
    var files = new NotebookFileGate(NotebookCourseSettingsFixtures.service(
        org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.class),
        bounds), sources, settings);
    service = new NotebookNoteService(notes, sources, settings, files);
    when(sources.findByHash(any(), any(), anyString())).thenReturn(Optional.empty());
    when(notes.insert(any())).thenAnswer(call -> {
      NotebookNotePort.NewNote note = call.getArgument(0);
      return source(UUID.randomUUID(), note.name(), NotebookSourceState.QUEUED);
    });
  }

  private static NotebookSource source(UUID id, String name, NotebookSourceState state) {
    return new NotebookSource(id, COURSE, STUDENT, NotebookSourceKind.NOTE, name, null, state, null, AT, false);
  }

  private static NotebookNote note(UUID id, String name, String content, NoteFormat format) {
    return new NotebookNote(source(id, name, NotebookSourceState.READY), format, content);
  }

  private static void assertCode(Throwable thrown, String code) {
    assertThat(thrown).isInstanceOf(CodedException.class);
    assertThat(((CodedException) thrown).code()).isEqualTo(code);
  }

  @Test
  void aNoteIsSavedQueuedWithItsTitleFormatTextHashAndTheRequestTrace() {
    var created = service.create(COURSE, ACTOR, new NoteDraft("  Resumen de pilas  ", TEXT, "MD"));

    assertThat(created.kind()).isEqualTo(NotebookSourceKind.NOTE);
    assertThat(created.state()).isEqualTo(NotebookSourceState.QUEUED);
    var saved = ArgumentCaptor.forClass(NotebookNotePort.NewNote.class);
    verify(notes).insert(saved.capture());
    assertThat(saved.getValue().name()).isEqualTo("Resumen de pilas");
    assertThat(saved.getValue().format()).isEqualTo(NoteFormat.MD);
    assertThat(saved.getValue().body()).isEqualTo(TEXT);
    assertThat(saved.getValue().hash()).isEqualTo(NotebookNote.hashOf(TEXT));
    assertThat(saved.getValue().learnerId()).isEqualTo(STUDENT);
    assertThat(saved.getValue().trace().requestId()).isEqualTo("req-1");
    assertThat(saved.getValue().trace().traceparent()).isEqualTo("00-trace-01");
  }

  @Test
  void theSameTextTwiceGivesTheSourceThatIsAlreadyThere() {
    var existing = source(UUID.randomUUID(), "ya estaba", NotebookSourceState.READY);
    when(sources.findByHash(COURSE, STUDENT, NotebookNote.hashOf(TEXT))).thenReturn(Optional.of(existing));

    assertThat(service.create(COURSE, ACTOR, new NoteDraft("otra", TEXT, "txt"))).isSameAs(existing);
    verify(notes, never()).insert(any());
  }

  @Test
  void twoEqualRequestsAtTheSameTimeEndUpWithTheSameSource() {
    doThrow(new DuplicateKeyException("duplicada")).when(notes).insert(any());

    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", TEXT, "txt")))
        .isInstanceOf(DuplicateKeyException.class);
    verify(sources, org.mockito.Mockito.times(1)).findByHash(any(), any(), anyString());
  }

  @Test
  void aStudentCannotKeepMoreNotesThanTheLimitOfOwnSources() {
    when(sources.count(COURSE, STUDENT)).thenReturn(2);

    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", TEXT, "md")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED));
    verify(notes, never()).insert(any());
  }

  @Test
  void aNoteWithAnUnknownFormatOrTooLittleTextIsRejectedAndOneTooLongIsTooLarge() {
    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", TEXT, "pdf")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", TEXT, null)))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", "muy corta", "txt")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", null, "txt")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    assertThatThrownBy(() -> service.create(COURSE, ACTOR, new NoteDraft("t", "a".repeat(501), "txt")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_FILE_TOO_LARGE));
    verify(notes, never()).insert(any());
  }

  @Test
  void anOwnNoteIsOpenedAndAnotherStudentsOrNonexistentOneIsNotFound() {
    UUID id = UUID.randomUUID();
    var mine = note(id, "mía", TEXT, NoteFormat.MD);
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(mine));

    assertThat(service.get(COURSE, ACTOR, id)).isSameAs(mine);
    assertThatThrownBy(() -> service.get(COURSE, ACTOR, UUID.randomUUID()))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
  }

  @Test
  void editingTheTextReplacesItAndSendsTheNoteBackToTheQueue() {
    UUID id = UUID.randomUUID();
    String edited = TEXT + " Se agrega algo más.";
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(note(id, "vieja", TEXT, NoteFormat.TXT)),
        Optional.of(new NotebookNote(source(id, "nueva", NotebookSourceState.QUEUED), NoteFormat.MD, edited)));
    when(notes.update(eq(id), eq(COURSE), eq(STUDENT), any())).thenReturn(true);

    var result = service.update(COURSE, ACTOR, id, new NoteDraft(" nueva ", edited, "md"));

    assertThat(result.reindexed()).isTrue();
    assertThat(result.source().state()).isEqualTo(NotebookSourceState.QUEUED);
    var edit = ArgumentCaptor.forClass(NotebookNotePort.Edit.class);
    verify(notes).update(eq(id), eq(COURSE), eq(STUDENT), edit.capture());
    assertThat(edit.getValue().name()).isEqualTo("nueva");
    assertThat(edit.getValue().format()).isEqualTo(NoteFormat.MD);
    assertThat(edit.getValue().body()).isEqualTo(edited);
    assertThat(edit.getValue().hash()).isEqualTo(NotebookNote.hashOf(edited));
  }

  @Test
  void changingOnlyTheFormatAlsoReindexesBecauseTheTextIsReadDifferently() {
    UUID id = UUID.randomUUID();
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(note(id, "n", TEXT, NoteFormat.TXT)));
    when(notes.update(eq(id), eq(COURSE), eq(STUDENT), any())).thenReturn(true);

    assertThat(service.update(COURSE, ACTOR, id, new NoteDraft("n", TEXT, "html")).reindexed()).isTrue();
  }

  @Test
  void changingOnlyTheTitleRenamesWithoutReindexing() {
    UUID id = UUID.randomUUID();
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(note(id, "vieja", TEXT, NoteFormat.MD)));

    var result = service.update(COURSE, ACTOR, id, new NoteDraft("nueva", TEXT, "md"));

    assertThat(result.reindexed()).isFalse();
    verify(sources).rename(id, COURSE, STUDENT, "nueva");
    verify(notes, never()).update(any(), any(), any(), any());
  }

  @Test
  void savingTheSameThingAgainDoesNothing() {
    UUID id = UUID.randomUUID();
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(note(id, "igual", TEXT, NoteFormat.MD)));

    assertThat(service.update(COURSE, ACTOR, id, new NoteDraft("igual", TEXT, "md")).reindexed()).isFalse();
    verify(sources, never()).rename(any(), any(), any(), any());
    verify(notes, never()).update(any(), any(), any(), any());
  }

  @Test
  void editingANoteIntoTheSameTextAsAnotherSourceOfTheStudentIsRejected() {
    UUID id = UUID.randomUUID();
    String edited = TEXT + " distinto";
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(note(id, "n", TEXT, NoteFormat.MD)));
    when(sources.findByHash(COURSE, STUDENT, NotebookNote.hashOf(edited)))
        .thenReturn(Optional.of(source(UUID.randomUUID(), "otra", NotebookSourceState.READY)));

    assertThatThrownBy(() -> service.update(COURSE, ACTOR, id, new NoteDraft("n", edited, "md")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    verify(notes, never()).update(any(), any(), any(), any());
  }

  @Test
  void aRaceOnTheUniqueHashWhileEditingIsAlsoADuplicateAndANoteDeletedMeanwhileIsNotFound() {
    UUID id = UUID.randomUUID();
    String edited = TEXT + " distinto";
    when(notes.find(id, COURSE, STUDENT)).thenReturn(Optional.of(note(id, "n", TEXT, NoteFormat.MD)));
    doThrow(new DuplicateKeyException("choque")).when(notes).update(eq(id), eq(COURSE), eq(STUDENT), any());

    assertThatThrownBy(() -> service.update(COURSE, ACTOR, id, new NoteDraft("n", edited, "md")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));

    doReturn(false).when(notes).update(eq(id), eq(COURSE), eq(STUDENT), any());
    assertThatThrownBy(() -> service.update(COURSE, ACTOR, id, new NoteDraft("n", edited, "md")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
  }

  @Test
  void editingAnotherStudentsNoteIsNotFoundAndNeverReachesThePort() {
    assertThatThrownBy(() -> service.update(COURSE, ACTOR, UUID.randomUUID(), new NoteDraft("n", TEXT, "md")))
        .satisfies(thrown -> assertCode(thrown, CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
    verify(notes, never()).update(any(), any(), any(), any());
  }

  @Test
  void theOwnerIsLockedBeforeCheckingTheLimitAndTheDuplicate() {
    service.create(COURSE, ACTOR, new NoteDraft("Pilas", TEXT, "txt"));

    var order = org.mockito.Mockito.inOrder(sources, notes);
    order.verify(sources).lockOwner(COURSE, STUDENT);
    order.verify(sources).findByHash(any(), any(), anyString());
    order.verify(sources).count(COURSE, STUDENT);
    order.verify(notes).insert(any());
  }
}

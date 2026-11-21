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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSelectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Guardar valida que cada fuente sea del alumno en el curso y no dice cuál
 * falló; leer descarta lo que ya no existe sin borrar nada de lo guardado. */
class NotebookSelectionServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID CONVERSATION = UUID.randomUUID();
  private static final UUID RECENT = UUID.randomUUID();
  private static final UUID DOC_A = UUID.randomUUID();
  private static final UUID DOC_B = UUID.randomUUID();
  private static final UUID OWN = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req", null);

  private final NotebookSelectionPort selections = mock(NotebookSelectionPort.class);
  private final NotebookConversationService conversations = mock(NotebookConversationService.class);
  private final AgentChatSources courseSources = mock(AgentChatSources.class);
  private final NotebookSourceService ownSources = mock(NotebookSourceService.class);
  private final NotebookSelectionService service =
      new NotebookSelectionService(selections, conversations, courseSources, ownSources);

  @BeforeEach
  void setUp() {
    when(conversations.resolve(COURSE, ACTOR, CONVERSATION)).thenReturn(CONVERSATION);
    when(conversations.resolve(COURSE, ACTOR, null)).thenReturn(RECENT);
    when(courseSources.list(COURSE, ACTOR)).thenReturn(List.of(
        new AgentChatSources.Source(DOC_A, "a.pdf", "Unidad 1"), new AgentChatSources.Source(DOC_B, "b.pdf", null)));
    when(ownSources.list(COURSE, ACTOR)).thenReturn(List.of(new NotebookSource(OWN, COURSE, STUDENT,
        NotebookSourceKind.NOTE, "nota", null, NotebookSourceState.READY, null, OffsetDateTime.now(), false)));
    when(selections.find(any(), any(), any())).thenReturn(Optional.empty());
  }

  @Test
  void withoutASavedSelectionTheConversationUsesAllTheMaterial() {
    assertThat(service.get(COURSE, ACTOR, CONVERSATION)).isEqualTo(NotebookSourceSelection.ALL);
  }

  @Test
  void readingLeavesOutWhatNoLongerExistsAndKeepsTheOrderAndTheNullMeaningAll() {
    UUID retired = UUID.randomUUID();
    UUID deletedOwn = UUID.randomUUID();
    when(selections.find(COURSE, STUDENT, CONVERSATION)).thenReturn(Optional.of(
        new NotebookSourceSelection(List.of(DOC_B, retired, DOC_A), List.of(deletedOwn, OWN))));
    when(selections.find(COURSE, STUDENT, RECENT)).thenReturn(Optional.of(
        new NotebookSourceSelection(null, List.of(deletedOwn))));

    assertThat(service.get(COURSE, ACTOR, CONVERSATION)).isEqualTo(
        new NotebookSourceSelection(List.of(DOC_B, DOC_A), List.of(OWN)));
    assertThat(service.get(COURSE, ACTOR, null)).isEqualTo(new NotebookSourceSelection(null, List.of()));
    verify(selections, never()).save(any(), any(), any(), any());
  }

  @Test
  void savingStoresWhatTheStudentChoseForThatConversationOnly() {
    var chosen = new NotebookSourceSelection(List.of(DOC_A), List.of(OWN));

    assertThat(service.save(COURSE, ACTOR, CONVERSATION, chosen)).isEqualTo(chosen);
    assertThat(service.save(COURSE, ACTOR, null, new NotebookSourceSelection(null, List.of()))
        .documentIds()).isNull();

    verify(selections).save(COURSE, STUDENT, CONVERSATION, chosen);
    verify(selections).save(COURSE, STUDENT, RECENT, new NotebookSourceSelection(null, List.of()));
  }

  @Test
  void aSourceThatIsNotOfTheStudentInTheCourseIsNotFoundWithoutSayingWhich() {
    var foreignDocument = new NotebookSourceSelection(List.of(DOC_A, UUID.randomUUID()), List.of());
    var foreignOwn = new NotebookSourceSelection(List.of(DOC_A), List.of(UUID.randomUUID()));

    for (var requested : List.of(foreignDocument, foreignOwn)) {
      assertThatThrownBy(() -> service.save(COURSE, ACTOR, CONVERSATION, requested))
          .isInstanceOfSatisfying(CodedException.class, e -> {
            assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND);
            assertThat(e.getMessage()).doesNotContain(requested.ownSourceIds().toString());
          });
    }
    verify(selections, never()).save(any(), any(), any(), any());
  }

  @Test
  void aConversationOfSomeoneElseDoesNotExistForReadingOrSaving() {
    doThrow(new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Conversación no encontrada"))
        .when(conversations).resolve(COURSE, ACTOR, CONVERSATION);

    assertThatThrownBy(() -> service.get(COURSE, ACTOR, CONVERSATION)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.save(COURSE, ACTOR, CONVERSATION, NotebookSourceSelection.ALL))
        .isInstanceOf(CodedException.class);
    verify(selections, never()).save(any(), any(), any(), any());
  }
}

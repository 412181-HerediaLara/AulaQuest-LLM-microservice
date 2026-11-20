package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourceTextPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookPageText;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El texto de una fuente propia sale de lo que se leyó, solo si está lista y
 * solo para su dueño. */
class NotebookSourceTextServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity CALLER = CallerIdentity.ofUser(STUDENT, "req-1", null);

  private final NotebookSourceService sources = mock(NotebookSourceService.class);
  private final NotebookSourceTextPort texts = mock(NotebookSourceTextPort.class);
  private final NotebookSourceTextService service =
      new NotebookSourceTextService(sources, texts, new TextChunker(1000, 200, 50));

  private static NotebookSource source(NotebookSourceState state) {
    return new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "a.pdf", null, state,
        null, OffsetDateTime.parse("2026-11-19T12:00:00Z"), false);
  }

  @Test
  void aReadySourceGivesItsTextPageByPage() {
    var ready = source(NotebookSourceState.READY);
    when(sources.get(COURSE, CALLER, ready.id())).thenReturn(ready);
    when(texts.fragments(ready.id(), COURSE, STUDENT)).thenReturn(List.of(
        new NotebookPageText(1, "Uno."), new NotebookPageText(2, "Dos.")));

    var read = service.read(COURSE, CALLER, ready.id());

    assertThat(read.source()).isSameAs(ready);
    assertThat(read.pages()).extracting(NotebookPageText::text).containsExactly("Uno.", "Dos.");
  }

  @Test
  void aSourceThatIsNotReadyHasNoPagesAndIsNotRead() {
    var queued = source(NotebookSourceState.QUEUED);
    when(sources.get(COURSE, CALLER, queued.id())).thenReturn(queued);

    assertThat(service.read(COURSE, CALLER, queued.id()).pages()).isEmpty();
    verifyNoInteractions(texts);
  }

  @Test
  void aSourceOfAnotherStudentIsNotFound() {
    UUID id = UUID.randomUUID();
    when(sources.get(any(), any(), any())).thenThrow(
        new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada"));

    assertThatThrownBy(() -> service.read(COURSE, CALLER, id)).isInstanceOf(CodedException.class);
    verify(sources).get(COURSE, CALLER, id);
    verifyNoInteractions(texts);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Original;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceOriginalService.OriginalFile;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El archivo de una fuente propia por una sola ruta: el PDF generado o el original subido. */
class NotebookSourceFileServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", null);
  private static final byte[] PDF = "%PDF-1.7\n%âãÏÓ\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.ISO_8859_1);

  private final NotebookSourcePort sources = mock(NotebookSourcePort.class);
  private final NotebookSourceOriginalService originals = mock(NotebookSourceOriginalService.class);
  private final NotebookPdfService pdfs = mock(NotebookPdfService.class);
  private final NotebookSourceFileService service = new NotebookSourceFileService(sources, originals, pdfs);

  private NotebookSource stored(NotebookSourceKind kind) {
    var source = new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, kind, "Micro: Kafka", null,
        NotebookSourceState.READY, null, OffsetDateTime.parse("2026-11-22T10:00:00Z"), kind == NotebookSourceKind.PDF);
    when(sources.find(source.id(), COURSE, STUDENT)).thenReturn(Optional.of(source));
    return source;
  }

  @Test
  void aGeneratedPdfComesFromWhatTheNotebookWroteInlineAndWithAPdfName() {
    var source = stored(NotebookSourceKind.PDF);
    when(pdfs.download(COURSE, ACTOR, source.id()))
        .thenReturn(new NotebookPdfJobPort.StoredFile("Micro: Kafka", PDF, 2));

    var file = service.file(COURSE, ACTOR, source.id());

    assertThat(file.inline()).isTrue();
    assertThat(file.original().name()).isEqualTo("Micro- Kafka.pdf");
    assertThat(file.original().mediaType()).isEqualTo("application/pdf");
    assertThat(file.original().bytes()).isEqualTo(PDF);
    verify(originals, never()).file(any(), any(), any());
  }

  @Test
  void anyOtherSourceGivesItsUploadedOriginal() {
    var source = stored(NotebookSourceKind.FILE);
    var original = new OriginalFile(new Original("tp.docx", "application/msword", new byte[] {1}), false);
    when(originals.file(COURSE, ACTOR, source.id())).thenReturn(original);

    assertThat(service.file(COURSE, ACTOR, source.id())).isEqualTo(original);
    verify(pdfs, never()).download(any(), any(), any());
  }

  // El 409 de un PDF en preparación y el 404 de uno fallido los decide el servicio del PDF.
  @Test
  void aPdfThatIsNotReadyKeepsTheProblemOfThePdfService() {
    var source = stored(NotebookSourceKind.PDF);
    when(pdfs.download(COURSE, ACTOR, source.id())).thenThrow(new CodedException(
        CatalogCodes.LLM_NOTEBOOK_PDF_NOT_READY, "El PDF todavía se está generando"));

    assertThatThrownBy(() -> service.file(COURSE, ACTOR, source.id()))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PDF_NOT_READY);
  }

  @Test
  void aSourceOfAnotherStudentOrThatDoesNotExistIsANotFound() {
    UUID missing = UUID.randomUUID();
    when(sources.find(missing, COURSE, STUDENT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.file(COURSE, ACTOR, missing))
        .extracting(failure -> ((CodedException) failure).code())
        .isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND);
    verify(originals, never()).file(any(), any(), any());
    verify(pdfs, never()).download(any(), any(), any());
  }
}

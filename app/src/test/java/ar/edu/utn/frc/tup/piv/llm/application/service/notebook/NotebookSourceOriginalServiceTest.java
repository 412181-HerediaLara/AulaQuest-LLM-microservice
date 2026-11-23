package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Original;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El original de una fuente propia: solo un PDF de verdad va incrustado. */
class NotebookSourceOriginalServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID SOURCE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", null);
  private static final byte[] PDF = "%PDF-1.7\n%âãÏÓ\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.ISO_8859_1);

  private final NotebookSourcePort sources = mock(NotebookSourcePort.class);
  private final NotebookSourceOriginalService service = new NotebookSourceOriginalService(sources);

  private void stored(String mediaType, byte[] bytes) {
    when(sources.original(SOURCE, COURSE, STUDENT)).thenReturn(Optional.of(new Original("a", mediaType, bytes)));
  }

  @Test
  void aRealPdfGoesInline() {
    stored("application/pdf", PDF);

    var file = service.file(COURSE, ACTOR, SOURCE);

    assertThat(file.inline()).isTrue();
    assertThat(file.original().bytes()).isEqualTo(PDF);
  }

  @Test
  void aPdfTypeWithoutThePdfSignatureIsOnlyDownloaded() {
    stored("application/pdf", "<html>no</html>".getBytes(StandardCharsets.UTF_8));

    assertThat(service.file(COURSE, ACTOR, SOURCE).inline()).isFalse();
  }

  @Test
  void anythingElseIsDownloadedEvenWithAPdfInside() {
    stored("text/markdown", PDF);

    assertThat(service.file(COURSE, ACTOR, SOURCE).inline()).isFalse();
  }

  @Test
  void withoutAStoredOriginalOrFromAnotherStudentItIsANotFound() {
    when(sources.original(SOURCE, COURSE, STUDENT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.file(COURSE, ACTOR, SOURCE)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
  }
}

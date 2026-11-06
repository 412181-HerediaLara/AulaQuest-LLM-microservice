package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositorySnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RepositoryMaterialExtractorTest {

  private final RepositoryExtractionPort extraction = mock(RepositoryExtractionPort.class);

  @Test
  void passesTheConfiguredLimitsToTheExtraction() {
    RepositoryLimits limits = new RepositoryLimits(1, 1_000, 500, 2);
    RepositoryMaterialExtractor extractor = new RepositoryMaterialExtractor(extraction, limits);
    RagIngestionJob job = repositoryJob();
    RepositorySnapshot snapshot = snapshot(ExtractedPage.deRepositorio(
        1, "Texto del repositorio.", "docs/02-arquitectura/01-intro.md", "sha"));
    when(extraction.extract(job.url(), job.sourceRef(), job.sourcePath(), limits))
        .thenReturn(snapshot);

    assertThat(extractor.extract(job)).containsExactlyElementsOf(snapshot.pages());
    verify(extraction).extract(job.url(), job.sourceRef(), job.sourcePath(), limits);
  }

  @Test
  void anEmptyRepositoryIsARejection() {
    RepositoryMaterialExtractor extractor = new RepositoryMaterialExtractor(extraction);
    RagIngestionJob job = repositoryJob();
    when(extraction.extract(job.url(), job.sourceRef(), job.sourcePath(),
        RepositoryLimits.DEFAULTS)).thenReturn(snapshot());

    assertThatThrownBy(() -> extractor.extract(job))
        .isInstanceOf(MaterialRejectionException.class)
        .satisfies(error -> assertThat(((MaterialRejectionException) error).code())
            .isEqualTo("QUALITY_CHECK_FAILED"));
  }

  private static RagIngestionJob repositoryJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "c1", SourceType.REPOSITORY, "https://github.com/utn-frc/apuntes", null, 1,
            new RagIngestionJob.Correlation("tp", "req"),
            null, null, null, "apuntes", null, null, null, null,
            "main", "docs/02-arquitectura", "CC-BY-4.0", null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
  }

  private static RepositorySnapshot snapshot(ExtractedPage... pages) {
    return new RepositorySnapshot(
        "sha", "https://github.com/utn-frc/apuntes", null, List.of(pages), List.of());
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import org.junit.jupiter.api.Test;

class HttpExtractionErrorResolverTest {

  @Test
  void clientErrorEvaluation() {
    assertThat(HttpExtractionErrorResolver.isClientError(400)).isTrue();
    assertThat(HttpExtractionErrorResolver.isClientError(404)).isTrue();
    assertThat(HttpExtractionErrorResolver.isClientError(499)).isTrue();
    assertThat(HttpExtractionErrorResolver.isClientError(399)).isFalse();
    assertThat(HttpExtractionErrorResolver.isClientError(500)).isFalse();
  }

  @Test
  void repositoryCodeResolutions() {
    assertThat(HttpExtractionErrorResolver.repositoryCode(404))
        .isEqualTo(RagIngestionJobWorker.OBJECT_NOT_FOUND);
    assertThat(HttpExtractionErrorResolver.repositoryCode(403))
        .isEqualTo(RagIngestionJobWorker.SOURCE_REJECTED);
    assertThat(HttpExtractionErrorResolver.repositoryCode(500))
        .isEqualTo(RagIngestionJobWorker.SOURCE_UNREACHABLE);
  }

  @Test
  void downloadCodeResolutions() {
    assertThat(HttpExtractionErrorResolver.downloadCode(404))
        .isEqualTo(RagIngestionJobWorker.OBJECT_NOT_FOUND);
    assertThat(HttpExtractionErrorResolver.downloadCode(413))
        .isEqualTo(RagIngestionJobWorker.SIZE_LIMIT_EXCEEDED);
    assertThat(HttpExtractionErrorResolver.downloadCode(403))
        .isEqualTo(RagIngestionJobWorker.OBJECT_ACCESS_DENIED);
    assertThat(HttpExtractionErrorResolver.downloadCode(500))
        .isEqualTo(RagIngestionJobWorker.SOURCE_UNREACHABLE);
  }

  @Test
  void downloadDiagnosticsResolutions() {
    MaterialFailureDiagnostic diag404 =
        HttpExtractionErrorResolver.diagnosticForDownload(new ObjectDownloadException("http://x", 404));
    assertThat(diag404.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag404.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE);

    MaterialFailureDiagnostic diag413 =
        HttpExtractionErrorResolver.diagnosticForDownload(new ObjectDownloadException("http://x", 413));
    assertThat(diag413.reason()).isEqualTo(MaterialIndexingFailureReason.SIZE_LIMIT_EXCEEDED.name());
    assertThat(diag413.subReason()).isEqualTo("SIZE_LIMIT_EXCEEDED");

    MaterialFailureDiagnostic diag403 =
        HttpExtractionErrorResolver.diagnosticForDownload(new ObjectDownloadException("http://x", 403));
    assertThat(diag403.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag403.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED);

    MaterialFailureDiagnostic diag500 =
        HttpExtractionErrorResolver.diagnosticForDownload(new ObjectDownloadException("http://x", 500));
    assertThat(diag500.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag500.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE);
  }

  @Test
  void htmlDiagnosticsResolutions() {
    MaterialFailureDiagnostic diag403 =
        HttpExtractionErrorResolver.diagnosticForHtml(new HtmlExtractionException("http://x", 403));
    assertThat(diag403.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag403.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED);

    MaterialFailureDiagnostic diag500 =
        HttpExtractionErrorResolver.diagnosticForHtml(new HtmlExtractionException("http://x", 500));
    assertThat(diag500.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag500.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE);
  }

  @Test
  void repositoryDiagnosticsResolutions() {
    MaterialFailureDiagnostic diag404 =
        HttpExtractionErrorResolver.diagnosticForRepository(new RepositoryExtractionException("repo", 404));
    assertThat(diag404.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag404.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE);

    MaterialFailureDiagnostic diag401 =
        HttpExtractionErrorResolver.diagnosticForRepository(new RepositoryExtractionException("repo", 401));
    assertThat(diag401.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag401.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED);

    MaterialFailureDiagnostic diag500 =
        HttpExtractionErrorResolver.diagnosticForRepository(new RepositoryExtractionException("repo", 500));
    assertThat(diag500.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag500.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE);
  }

  @Test
  void courseContentDiagnosticsResolutions() {
    MaterialFailureDiagnostic diag403 =
        HttpExtractionErrorResolver.diagnosticForCourseContent(new CourseContentException("c", 403, "denied"));
    assertThat(diag403.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name());
    assertThat(diag403.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED);

    MaterialFailureDiagnostic diag503 =
        HttpExtractionErrorResolver.diagnosticForCourseContent(new CourseContentException("c", 503, "unavailable"));
    assertThat(diag503.reason()).isEqualTo(MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name());
    assertThat(diag503.subReason()).isEqualTo(MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE);
  }
}

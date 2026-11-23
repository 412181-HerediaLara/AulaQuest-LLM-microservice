package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.worker.MaterialFailureDiagnosticResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Prueba un enlace antes de cargarlo como material (issue #557): lo lee con
 * el mismo extractor que el indexado y, si falla, devuelve el mismo
 * diagnóstico que después llegaría como {@code indexing_failure_*}. Así el
 * docente sabe al momento que una página armada con JavaScript no se puede
 * leer, en vez de enterarse cuando el material ya quedó en {@code FAILED}. */
@Service
public class RagLinkCheckService {
  /** Sub-código propio de esta prueba: la página respondió pero sin texto. */
  public static final String SUB_PAGE_WITHOUT_TEXT = "PAGE_WITHOUT_TEXT";
  /** Sub-código del extractor para una SPA. */
  static final String SUB_SPA = "SPA_REQUIRES_JAVASCRIPT";
  /** Pista para una página que respondió 200 sin texto legible. */
  static final String HINT_PAGE_WITHOUT_TEXT =
      "La página no tiene texto que el tutor pueda leer. Usá un enlace a una página con el contenido escrito.";
  /** Status de una respuesta que llegó bien. */
  private static final int HTTP_OK = 200;
  /** Bitácora sin la URL: puede llevar datos del docente en la consulta. */
  private static final Logger LOG = LoggerFactory.getLogger(RagLinkCheckService.class);

  /** Extractor del indexado, con la guarda de destinos públicos. */
  private final UrlExtractionPort pages;

  /** @param pagesParam extractor de páginas del indexado */
  public RagLinkCheckService(UrlExtractionPort pagesParam) {
    this.pages = pagesParam;
  }

  /** @param url enlace a probar
   * @return si el tutor podría leerlo y, si no, el motivo */
  public Result check(String url) {
    try {
      pages.extractMainText(url);
      return Result.ok();
    } catch (HtmlExtractionException failure) {
      MaterialFailureDiagnostic diagnostic = MaterialFailureDiagnosticResolver.diagnosticFor(failure);
      if (failure.httpStatus() == HTTP_OK && !SUB_SPA.equals(diagnostic.subReason())) {
        diagnostic = new MaterialFailureDiagnostic(
            MaterialIndexingFailureReason.INVALID_FILE.name(), SUB_PAGE_WITHOUT_TEXT, HINT_PAGE_WITHOUT_TEXT);
      }
      LOG.info("Enlace no legible [status={}, subReason={}]", failure.httpStatus(), diagnostic.subReason());
      return Result.failed(diagnostic);
    }
  }

  /** Resultado de la prueba.
   * @param readable {@code true} si se pudo leer texto
   * @param diagnostic motivo si no se pudo, o {@code null} */
  public record Result(boolean readable, MaterialFailureDiagnostic diagnostic) {
    static Result ok() {
      return new Result(true, null);
    }

    static Result failed(MaterialFailureDiagnostic diagnostic) {
      return new Result(false, diagnostic);
    }
  }
}

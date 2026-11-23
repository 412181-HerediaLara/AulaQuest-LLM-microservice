package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Original;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceOriginalService.OriginalFile;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El archivo de una fuente propia por una sola ruta (SDD 22): un PDF
 * generado sale de lo que escribió el worker y el resto, del original
 * subido. Así {@code download_url} no depende del origen de la fuente y
 * {@code has_original} sigue hablando solo de lo subido. */
@Service
public class NotebookSourceFileService {
  /** Fuentes propias, siempre acotadas por curso y alumno. */
  private final NotebookSourcePort sources;
  /** Originales de las fuentes subidas. */
  private final NotebookSourceOriginalService originals;
  /** PDF generados de los resúmenes. */
  private final NotebookPdfService pdfs;

  /** @param sourcesParam fuentes propias
   * @param originalsParam originales de las fuentes subidas
   * @param pdfsParam PDF generados de los resúmenes */
  public NotebookSourceFileService(NotebookSourcePort sourcesParam, NotebookSourceOriginalService originalsParam,
      NotebookPdfService pdfsParam) {
    this.sources = sourcesParam;
    this.originals = originalsParam;
    this.pdfs = pdfsParam;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado, dueño de la fuente
   * @param sourceId fuente propia
   * @return el archivo y si va incrustado; 404 si es ajena o sin
   *     archivo, 409 si es un PDF que todavía se genera */
  public OriginalFile file(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    var source = sources.find(sourceId, courseCohortId, student.delegatedUserId())
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada"));
    if (source.kind() != NotebookSourceKind.PDF) {
      return originals.file(courseCohortId, student, sourceId);
    }
    var pdf = pdfs.download(courseCohortId, student, sourceId);
    var file = new Original(PdfConfig.fileNameOf(pdf.name()), NotebookSourceOriginalService.PDF, pdf.bytes());
    return new OriginalFile(file, NotebookSourceOriginalService.isPdf(pdf.bytes()));
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Original;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpPdfExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El archivo original de una fuente propia, tal cual se subió, para la vista
 * previa. Solo el dueño; una fuente sin original (subida antes de guardarlo, un
 * link, una nota) o ajena responde 404. */
@Service
public class NotebookSourceOriginalService {
  /** Tipo de un PDF. */
  static final String PDF = "application/pdf";

  /** Fuentes propias, siempre acotadas por curso y alumno. */
  private final NotebookSourcePort sources;

  /** @param sourcesParam fuentes propias */
  public NotebookSourceOriginalService(NotebookSourcePort sourcesParam) {
    this.sources = sourcesParam;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado, dueño de la fuente
   * @param sourceId fuente propia
   * @return el original y si se puede mostrar incrustado */
  public OriginalFile file(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    Original original = sources.original(sourceId, courseCohortId, student.delegatedUserId())
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND,
            "La fuente no tiene el archivo original guardado", Map.of("sourceId", sourceId.toString())));
    return new OriginalFile(original, PDF.equalsIgnoreCase(original.mediaType()) && isPdf(original.bytes()));
  }

  // Solo un PDF de verdad va incrustado: lo demás se descarga.
  private static boolean isPdf(byte[] bytes) {
    try {
      HelpPdfExtractor.requirePdfSignature(bytes);
      return true;
    } catch (HelpPdfValidationException notPdf) {
      return false;
    }
  }

  /** @param original nombre, tipo y bytes tal cual se subieron
   * @param inline si es un PDF válido que se puede mostrar en la página */
  public record OriginalFile(Original original, boolean inline) { }
}

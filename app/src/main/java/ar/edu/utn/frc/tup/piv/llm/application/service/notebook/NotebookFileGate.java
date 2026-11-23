package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Aplica los topes de fuentes propias que rigen en el curso: el tamaño de
 * cada archivo, cuántos archivos tiene el alumno y cuántos links y notas. */
@Component
public class NotebookFileGate {
  /** Topes por curso. */
  private final NotebookCourseSettingsService courseLimits;
  /** Fuentes propias, para contar los archivos del alumno. */
  private final NotebookSourcePort sources;

  /** @param courseLimitsParam topes por curso
   * @param sourcesParam fuentes propias */
  public NotebookFileGate(NotebookCourseSettingsService courseLimitsParam, NotebookSourcePort sourcesParam) {
    this.courseLimits = courseLimitsParam;
    this.sources = sourcesParam;
  }

  /** @param courseCohortId curso
   * @return los topes que rigen para sus alumnos */
  public NotebookFileLimits limits(UUID courseCohortId) {
    return courseLimits.policy(courseCohortId).files();
  }

  /** @param courseCohortId curso
   * @param size bytes del archivo que se quiere sumar */
  public void requireSize(UUID courseCohortId, long size) {
    NotebookFileLimits limits = limits(courseCohortId);
    if (size > limits.maxFileBytes()) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_FILE_TOO_LARGE, "El archivo supera el tamaño máximo",
          Map.of("maxFileBytes", limits.maxFileBytes(), "maxFileMb", limits.maxFileMb()));
    }
  }

  /** Dos topes separados, los dos del curso: los archivos y los links y
   * notas, así 30 PDFs no dejan sin lugar a una nota.
   * @param courseCohortId curso
   * @param learner alumno, con su lock de altas tomado
   * @param kind qué fuente se quiere sumar */
  public void requireRoom(UUID courseCohortId, UUID learner, NotebookSourceKind kind) {
    // Un PDF generado ocupa un lugar de archivo, como un archivo subido (SDD 22, D10).
    int files = sources.countByKind(courseCohortId, learner, NotebookSourceKind.FILE)
        + sources.countByKind(courseCohortId, learner, NotebookSourceKind.PDF);
    NotebookFileLimits limits = limits(courseCohortId);
    if (kind.countsAsFile()) {
      int maxFiles = limits.maxFiles();
      if (files >= maxFiles) {
        throw new CodedException(CatalogCodes.LLM_NOTEBOOK_FILE_LIMIT_REACHED,
            "Ya tenés el máximo de archivos propios", Map.of("maxFiles", maxFiles));
      }
      return;
    }
    int maxLinksAndNotes = limits.maxLinksAndNotes();
    if (sources.count(courseCohortId, learner) - files >= maxLinksAndNotes) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED,
          "Ya tenés el máximo de links y notas propios", Map.of("maxLinksAndNotes", maxLinksAndNotes,
              "maxOwnSources", maxLinksAndNotes + limits.maxFiles()));
    }
  }
}

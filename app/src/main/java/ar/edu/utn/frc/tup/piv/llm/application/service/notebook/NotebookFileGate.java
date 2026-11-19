package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Aplica los topes de archivos que fijó el docente del curso: el tamaño de
 * cada archivo y cuántos archivos tiene el alumno, de cualquier tipo. */
@Component
public class NotebookFileGate {
  /** Topes por curso. */
  private final NotebookCourseSettingsService courseLimits;
  /** Fuentes propias, para contar los archivos del alumno. */
  private final NotebookSourcePort sources;
  /** Tope global de links y notas propios. */
  private final int ownSourcesLimit;

  /** @param courseLimitsParam topes por curso
   * @param sourcesParam fuentes propias
   * @param notebookParam límites globales del cuaderno */
  public NotebookFileGate(NotebookCourseSettingsService courseLimitsParam, NotebookSourcePort sourcesParam,
      NotebookSettings notebookParam) {
    this.courseLimits = courseLimitsParam;
    this.sources = sourcesParam;
    this.ownSourcesLimit = notebookParam.maxOwnSources();
  }

  /** @return links y notas que puede tener un alumno; los archivos van aparte */
  public int maxLinksAndNotes() {
    return ownSourcesLimit;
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

  /** Dos topes separados: los archivos contra lo que fijó el docente y los
   * links y notas contra el global, así 30 PDFs no dejan sin lugar a una nota.
   * @param courseCohortId curso
   * @param learner alumno, con su lock de altas tomado
   * @param kind qué fuente se quiere sumar */
  public void requireRoom(UUID courseCohortId, UUID learner, NotebookSourceKind kind) {
    int files = sources.countByKind(courseCohortId, learner, NotebookSourceKind.FILE);
    if (kind == NotebookSourceKind.FILE) {
      int maxFiles = limits(courseCohortId).maxFiles();
      if (files >= maxFiles) {
        throw new CodedException(CatalogCodes.LLM_NOTEBOOK_FILE_LIMIT_REACHED,
            "Ya tenés el máximo de archivos propios", Map.of("maxFiles", maxFiles));
      }
      return;
    }
    if (sources.count(courseCohortId, learner) - files >= ownSourcesLimit) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED,
          "Ya tenés el máximo de links y notas propios", Map.of("maxLinksAndNotes", ownSourcesLimit,
              "maxOwnSources", ownSourcesLimit + limits(courseCohortId).maxFiles()));
    }
  }
}

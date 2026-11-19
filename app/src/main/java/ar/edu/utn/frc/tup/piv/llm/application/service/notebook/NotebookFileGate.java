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
  /** Tope global de fuentes propias (archivos, links y notas). */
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

  /** El tope total nunca queda por debajo del de archivos que fijó el docente:
   * si subió los archivos a 30, el alumno puede tener 30 fuentes.
   * @param courseCohortId curso
   * @return fuentes propias que puede tener, de cualquier tipo */
  public int maxOwnSources(UUID courseCohortId) {
    return Math.max(ownSourcesLimit, limits(courseCohortId).maxFiles());
  }

  /** @param courseCohortId curso
   * @param learner alumno, con su lock de altas tomado */
  public void requireTotalRoom(UUID courseCohortId, UUID learner) {
    int max = maxOwnSources(courseCohortId);
    if (sources.count(courseCohortId, learner) >= max) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED,
          "Ya tenés el máximo de fuentes propias", Map.of("maxOwnSources", max));
    }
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

  /** Solo cuentan los archivos: los links y las notas no.
   * @param courseCohortId curso
   * @param learner alumno, con su lock de altas tomado
   * @param kind qué fuente se quiere sumar */
  public void requireRoom(UUID courseCohortId, UUID learner, NotebookSourceKind kind) {
    if (kind != NotebookSourceKind.FILE) {
      return;
    }
    int maxFiles = limits(courseCohortId).maxFiles();
    if (sources.countByKind(courseCohortId, learner, NotebookSourceKind.FILE) >= maxFiles) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_FILE_LIMIT_REACHED,
          "Ya tenés el máximo de archivos propios", Map.of("maxFiles", maxFiles));
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Límites del resumen en PDF (V331, SDD 22): lo que fija el ADMIN para la
 * organización y lo que fija el docente para el curso. El tope de archivos es
 * la misma columna que usa la configuración del cuaderno. */
public interface NotebookPdfSettingsPort {

  /** Lo de la organización.
   * @param pdfEnabled si se puede crear PDF
   * @param pdfMaxPages hojas máximas por PDF */
  record Platform(boolean pdfEnabled, int pdfMaxPages) { }

  /** Lo que fijó el docente; un {@code null} toma lo de la organización.
   * @param pdfEnabled si se puede crear PDF
   * @param pdfMaxPages hojas máximas por PDF
   * @param maxFiles archivos por alumno */
  record Course(Boolean pdfEnabled, Integer pdfMaxPages, Integer maxFiles) {
    /** Sin nada fijado. */
    public static final Course NONE = new Course(null, null, null);
  }

  /** @param courseCohortId curso
   * @return lo de la organización del curso, si la organización guardó su
   *     configuración */
  Optional<Platform> platformForCourse(UUID courseCohortId);

  /** @param organizationId organización
   * @return lo de la organización, si guardó su configuración */
  Optional<Platform> platform(UUID organizationId);

  /** Último guardado de la fila, compartida con el resto del cuaderno.
   * @param updatedAt cuándo
   * @param updatedBy quién */
  record Saved(Instant updatedAt, UUID updatedBy) { }

  /** @param organizationId organización
   * @return quién y cuándo guardó, si la organización tiene configuración */
  Optional<Saved> platformSaved(UUID organizationId);

  /** @param courseCohortId curso
   * @return lo que fijó el docente, o {@link Course#NONE} */
  Course course(UUID courseCohortId);

  /** Guarda lo del docente, sin tocar el resto de la configuración del curso.
   * @param courseCohortId curso
   * @param values lo nuevo
   * @param actor docente */
  void saveCourse(UUID courseCohortId, Course values, UUID actor);

  /** Guarda lo de la organización, que ya tiene su configuración del cuaderno.
   * @param organizationId organización
   * @param values lo nuevo
   * @param actor ADMIN
   * @return si la organización tenía su configuración guardada */
  boolean savePlatform(UUID organizationId, Platform values, UUID actor);
}

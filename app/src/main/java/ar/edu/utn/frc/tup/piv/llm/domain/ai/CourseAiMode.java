package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Optional;

/** Modo de IA de un curso/cohorte: decide si el servicio puede gastar en IA. */
public enum CourseAiMode {
  /** El curso usa IA: el camino con IA puede consumir. */
  AI_ENABLED,
  /** El curso no usa IA: no se llama a ningún modelo ni a embeddings. */
  NO_AI,
  /** No hay dato del curso (Courses no respondió o no informó el valor). */
  UNKNOWN;

  /** Estado de calibración aprobado requerido para la ejecución efectiva de IA. */
  public static final String APPROVED_STATUS = "APPROVED";

  /** @param calibrationStatus estado de calibración informado por Cursos
   * @return true si la calibración se encuentra aprobada */
  public static boolean isCalibrationApproved(String calibrationStatus) {
    return APPROVED_STATUS.equalsIgnoreCase(calibrationStatus);
  }

  /** @param aiEnabled indicador {@code ai_enabled} del curso, o vacío
   * @return {@code AI_ENABLED} o {@code NO_AI} según el dato y
   *     {@code UNKNOWN} sin dato */
  public static CourseAiMode fromEnabled(Optional<Boolean> aiEnabled) {
    if (aiEnabled == null || aiEnabled.isEmpty()) {
      return UNKNOWN;
    }
    return aiEnabled.get() ? AI_ENABLED : NO_AI;
  }

  /** @param aiEnabled intención del docente {@code ai_enabled}, o vacío
   * @param calibrationStatus estado de calibración informado por Cursos
   * @return {@code AI_ENABLED} si el docente quiere IA y está aprobada */
  public static CourseAiMode fromCohortState(Optional<Boolean> aiEnabled, String calibrationStatus) {
    if (aiEnabled == null || aiEnabled.isEmpty()) {
      return UNKNOWN;
    }
    if (!aiEnabled.get()) {
      return NO_AI;
    }
    return isCalibrationApproved(calibrationStatus) ? AI_ENABLED : NO_AI;
  }

  /** @return true solo si el curso usa IA de forma explícita */
  public boolean allowsAiSpend() {
    return this == AI_ENABLED;
  }
}

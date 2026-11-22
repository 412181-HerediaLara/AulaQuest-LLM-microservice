package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de la deriva del evaluador por corrida (V3). */
public interface CalibrationDriftPort {
  /** @param evaluationId evaluación publicada
   * @return la corrida de la evaluación; vacío si no tiene */
  Optional<RunContext> runOf(UUID evaluationId);

  /** Crea el estado de la corrida y lo toma con candado hasta el fin de la
   * transacción: dos correcciones simultáneas no emiten dos avisos.
   * @param run corrida y curso
   * @return el estado vigente */
  DriftState lockState(RunContext run);

  /** @param runId corrida de calibración
   * @param courseId curso-cohorte dueño de las evaluaciones
   * @param limit máximo de correcciones
   * @return las últimas correcciones de la corrida, la más reciente primero */
  List<Observation> recent(UUID runId, UUID courseId, int limit);

  /** Guarda el estado tras medir.
   * @param runId corrida de calibración
   * @param state estado nuevo
   * @param sampleCount correcciones medidas */
  void save(UUID runId, DriftState state, int sampleCount);

  /** @param runId corrida de calibración
   * @param courseId curso-cohorte
   * @param organizationId organización de la evaluación */
  record RunContext(UUID runId, UUID courseId, UUID organizationId) { }

  /** @param alerted si la corrida ya avisó y todavía no volvió a bajar
   * @param emissions avisos emitidos para la corrida */
  record DriftState(boolean alerted, int emissions) { }

  /** Una corrección con la nota original de la IA.
   * @param upheld si el docente mantuvo la nota
   * @param aiFinal nota final original
   * @param aiDimensions notas originales por dimensión
   * @param teacherFinal nota final del docente
   * @param teacherDimensions notas del docente */
  record Observation(boolean upheld, int aiFinal, Map<String, Integer> aiDimensions, int teacherFinal,
      Map<String, Integer> teacherDimensions) { }
}

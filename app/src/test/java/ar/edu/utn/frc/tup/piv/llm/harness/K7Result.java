package ar.edu.utn.frc.tup.piv.llm.harness;

import java.util.List;
import java.util.Map;

/**
 * Resultado de un recorrido de K7, tal como va al checkpoint y al reporte.
 *
 * @param id recorrido
 * @param label nombre legible
 * @param status COMPLETED, STEP_FAILED (se cortó en un paso, con el motivo) o NOT_RUN (no corrió: el curso del
 *     desafío no quedó calibrado)
 * @param reason motivo de un STEP_FAILED o un NOT_RUN; vacío si completó
 * @param chatTurns turnos de chat que mandó el docente
 * @param latenciesMs latencia de cada turno de chat (de mandarlo a verlo terminado)
 * @param invalidPatchTurns turnos con parche inválido: el segundo intento los rescató o terminaron FAILED
 * @param noPatchTurns turnos respondidos sin parche
 * @param failedTurns turnos que terminaron FAILED
 * @param manualEdits ediciones manuales que hicieron falta ({@code ETAPA: motivo})
 * @param teacherActions acciones normales del docente por pantalla (confirmar notas, aprobar, entregar)
 * @param cases casos generados, con su detalle
 * @param runState estado de la corrida de calibración (PASSED, FAILED, ...); vacío si no hubo
 * @param verdict por qué PASSED o FAILED
 * @param activated si la calibración quedó activa (curso) o asignada (desafío)
 * @param checks verificaciones propias del recorrido (nombre a resultado)
 * @param callsByStage llamadas al proveedor por etapa
 * @param totalCalls llamadas al proveedor del recorrido, con los reintentos por 429
 * @param rateLimited de ellas, las que el proveedor respondió con 429
 * @param reserved peor caso reservado antes de empezar
 * @param durationMs duración del recorrido
 */
record K7Result(String id, String label, String status, String reason, int chatTurns, List<Long> latenciesMs,
    int invalidPatchTurns, int noPatchTurns, int failedTurns, List<String> manualEdits, int teacherActions,
    List<CaseDetail> cases, String runState, String verdict, boolean activated, Map<String, String> checks,
    Map<String, Long> callsByStage, long totalCalls, long rateLimited, long reserved, long durationMs) {

  /** Recorrido completo. */
  static final String COMPLETED = "COMPLETED";
  /** Recorrido cortado en un paso. */
  static final String STEP_FAILED = "STEP_FAILED";
  /** Recorrido que no corrió. */
  static final String NOT_RUN = "NOT_RUN";

  /**
   * Un caso generado.
   *
   * @param index posición en el borrador
   * @param attempts intentos de generación (1 si no se regeneró)
   * @param outsideTolerance si el ensayo del elegido quedó fuera de la tolerancia
   * @param maxDeviation mayor desvío entre el ensayo y la nota de referencia, por dimensión; -1 sin ensayo
   * @param toReview si se aleja más de {@value #REVIEW_POINTS} puntos y el docente tiene que revisarlo
   */
  record CaseDetail(int index, int attempts, boolean outsideTolerance, int maxDeviation, boolean toReview) {

    /** Puntos de desvío a partir de los cuales el front avisa que hay que revisar el caso. */
    static final int REVIEW_POINTS = 15;
  }

  /** @return si el recorrido terminó, bien o mal, y por lo tanto no se repite al reanudar */
  boolean isFinal() {
    return COMPLETED.equals(status) || STEP_FAILED.equals(status);
  }

  /** @return casos regenerados al menos una vez */
  long regeneratedCases() {
    return cases.stream().filter(detail -> detail.attempts() > 1).count();
  }

  /** @return casos marcados para revisar */
  long casesToReview() {
    return cases.stream().filter(CaseDetail::toReview).count();
  }

  /**
   * @param id recorrido
   * @param label nombre
   * @param reason motivo
   * @param reserved reserva que no entró
   * @return resultado de un recorrido que no corrió
   */
  static K7Result notRun(String id, String label, String reason, long reserved) {
    return new K7Result(id, label, NOT_RUN, reason, 0, List.of(), 0, 0, 0, List.of(), 0, List.of(), "", "",
        false, Map.of(), Map.of(), 0, 0, reserved, 0);
  }
}

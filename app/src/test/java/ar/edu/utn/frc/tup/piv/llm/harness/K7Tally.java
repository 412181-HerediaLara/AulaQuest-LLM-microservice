package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.K7Result.CaseDetail;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Contadores mutables de un recorrido de K7; al terminar se convierten en un {@link K7Result}. */
final class K7Tally {

  int chatTurns;
  int invalidPatchTurns;
  int noPatchTurns;
  int failedTurns;
  int teacherActions;
  String runState = "";
  String verdict = "";
  boolean activated;
  final List<Long> latenciesMs = new ArrayList<>();
  final List<String> manualEdits = new ArrayList<>();
  final List<CaseDetail> cases = new ArrayList<>();
  final Map<String, String> checks = new LinkedHashMap<>();
  final Map<String, Long> callsByStage = new LinkedHashMap<>();

  /**
   * Suma llamadas a una etapa.
   *
   * @param stage etapa
   * @param calls llamadas al proveedor de esa etapa
   */
  void addCalls(String stage, long calls) {
    callsByStage.merge(stage, calls, Long::sum);
  }

  /**
   * @param head datos fijos del recorrido
   * @return el resultado
   */
  K7Result build(Head head) {
    return new K7Result(head.id(), head.label(), head.status(), head.reason(), chatTurns, List.copyOf(latenciesMs),
        invalidPatchTurns, noPatchTurns, failedTurns, List.copyOf(manualEdits), teacherActions, List.copyOf(cases),
        runState, verdict, activated, new LinkedHashMap<>(checks), new LinkedHashMap<>(callsByStage),
        head.totalCalls(), head.rateLimited(), head.reserved(), head.durationMs());
  }

  /**
   * Datos de cierre de un recorrido.
   *
   * @param id recorrido
   * @param label nombre
   * @param status estado final
   * @param reason motivo si no completó
   * @param totalCalls llamadas del recorrido
   * @param rateLimited de ellas, las respondidas con 429
   * @param reserved peor caso reservado
   * @param durationMs duración
   */
  record Head(String id, String label, String status, String reason, long totalCalls, long rateLimited,
      long reserved, long durationMs) { }
}

package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessTeamEvidence.CaseDecision;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessTeamEvidence.CaseStatus;
import java.util.List;

/**
 * Cifras del equipo en una corrida de calibración, para el checkpoint y el reporte.
 *
 * @param cases casos de la corrida
 * @param agreed casos con acuerdo de nivel entre A y B
 * @param chosen casos que resolvió el árbitro (CHOSEN)
 * @param doubt casos en duda (DOUBT)
 * @param soloA casos que se leyeron solo con A (equipo incompleto o sin evidencia)
 * @param callsA llamadas de A
 * @param callsB llamadas de B
 * @param callsArbiter llamadas del árbitro
 * @param effect efecto del paquete docente (ACERCA, SIN_EFECTO o ALEJA), o nulo si la corrida no lo mide
 */
record HarnessTeamStats(int cases, int agreed, int chosen, int doubt, int soloA, long callsA, long callsB,
    long callsArbiter, String effect) {

  /**
   * @param decisions decisión del equipo por caso
   * @param callsA llamadas de A durante la corrida
   * @param callsB llamadas de B
   * @param callsArbiter llamadas del árbitro
   * @param effect efecto medido por el servicio, o nulo
   * @return las cifras de la corrida
   */
  static HarnessTeamStats of(List<CaseDecision> decisions, long callsA, long callsB, long callsArbiter,
      String effect) {
    return new HarnessTeamStats(decisions.size(), count(decisions, CaseStatus.AGREEMENT),
        count(decisions, CaseStatus.CHOSEN), count(decisions, CaseStatus.DOUBT),
        count(decisions, CaseStatus.SOLO_A), callsA, callsB, callsArbiter, effect);
  }

  /** @return llamadas de los tres miembros */
  long totalCalls() {
    return callsA + callsB + callsArbiter;
  }

  /** @return llamadas de A por caso; cero sin casos */
  double callsPerCaseA() {
    return perCase(callsA);
  }

  /** @return llamadas de B por caso; cero sin casos */
  double callsPerCaseB() {
    return perCase(callsB);
  }

  /** @return llamadas del árbitro por caso; cero sin casos */
  double callsPerCaseArbiter() {
    return perCase(callsArbiter);
  }

  private double perCase(long calls) {
    return cases == 0 ? 0 : (double) calls / cases;
  }

  private static int count(List<CaseDecision> decisions, CaseStatus status) {
    return (int) decisions.stream().filter(decision -> decision.status() == status).count();
  }
}

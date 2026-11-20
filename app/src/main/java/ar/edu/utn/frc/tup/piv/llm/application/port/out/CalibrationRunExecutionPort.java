package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.EffectiveProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Persistence operations required by calibration execution. */
public interface CalibrationRunExecutionPort extends CalibrationRunFailurePort {
  /** Loads the application data for a run.
   * @param runId run identifier
   * @return execution data
   */
  CalibrationRunExecution loadExecution(UUID runId);
  /** Loads the effective profile captured for a run.
   * @param runId run identifier
   * @return profile when present
   */
  Optional<EffectiveProfile> loadEffectiveProfile(UUID runId);
  /** Persists scores and weights for a case.
   * @param runId run identifier
   * @param item case data
   * @param scores case scores
   * @param weights case weights
   */
  void saveCase(UUID runId, CalibrationCase item, Map<Dimension, Integer> scores,
      Map<Dimension, Integer> weights);
  /** Persists modular scores and weights for a case.
   * @param runId run identifier
   * @param item case data
   * @param scores modular scores
   * @param weights modular weights
   */
  void saveCaseModular(UUID runId, CalibrationCase item, Map<String, Integer> scores,
      Map<String, BigDecimal> weights);
  /** Updates completed case progress.
   * @param runId run identifier
   * @param value completed case count
   */
  void progress(UUID runId, int value);
  /** Records inference policy and provider fingerprint.
   * @param runId run identifier
   * @param policy inference policy
   * @param fingerprint provider fingerprint
   */
  void recordInference(UUID runId, String policy, String fingerprint);
  /** Finishes a run with its aggregate metrics.
   * @param runId run identifier
   * @param passed whether the run passed
   * @param mae mean absolute error
   * @param maxIndividualError maximum individual error
   * @return whether the run was still running and is now closed */
  boolean finish(UUID runId, boolean passed, BigDecimal mae, int maxIndividualError);
  /** Marks a run as failed.
   * @param runId run identifier
   * @param code failure code
   * @param detail failure detail
   * @return whether the run was still running and is now failed
   */
  @Override
  boolean fail(UUID runId, String code, String detail);
  /** Expires a run.
   * @param runId run identifier
   * @param reason expiration reason
   */
  void expire(UUID runId, String reason);
  /** Records the run verdict.
   * @param runId run identifier
   * @param code verdict code
   * @param detail verdict detail
   */
  void recordVerdict(UUID runId, String code, String detail);

  /** Salida guardada de un caso que una corrida derivada reutiliza.
   * @param median notas finales del modelo por clave
   * @param repetitions repeticiones válidas por clave, o nulo (previo a V295)
   * @param team lectura del equipo (JSON), o nulo si no usó equipo */
  record ReusedCase(Map<String, Integer> median, List<Map<String, Integer>> repetitions, String team) {
    /** Caso reutilizado de una corrida sin equipo.
     * @param medianParam notas finales
     * @param repetitionsParam repeticiones guardadas, o nulo */
    public ReusedCase(Map<String, Integer> medianParam, List<Map<String, Integer>> repetitionsParam) {
      this(medianParam, repetitionsParam, null);
    }
  }

  /** Guarda con el caso lo que leyó cada miembro del equipo y cómo se resolvió.
   * @param runId corrida
   * @param caseId caso del Golden Set
   * @param teamJson lectura del equipo, en JSON */
  default void saveTeamEvidence(UUID runId, UUID caseId, String teamJson) {
    // Los puertos sin evidencia del equipo la ignoran.
  }

  /** Guarda como artefacto de la corrida lo que leyeron A, B y el árbitro en un caso.
   * @param runId corrida
   * @param caseId caso del Golden Set
   * @param prompts hash de cada prompt y texto del de A/B
   * @param firstCase si es el primer caso: su prompt queda como prompt efectivo
   *     de la corrida */
  default void saveTeamPrompts(UUID runId, UUID caseId, TeamPrompts prompts, boolean firstCase) {
    // Los puertos sin artefactos de reproducibilidad lo ignoran.
  }

  /** Lo que recibieron los miembros del equipo en un caso.
   * @param abSha256 SHA-256 del prompt de A y de B
   * @param abText texto completo del prompt de A y de B
   * @param arbiterSha256 SHA-256 del prompt del árbitro, o nulo si no se lo consultó
   * @param arbiterText texto completo del prompt del árbitro (sistema y usuario), o
   *     nulo si no se lo consultó: el mismo contexto base y conversación que A y B,
   *     más los veredictos de ese caso */
  record TeamPrompts(String abSha256, String abText, String arbiterSha256, String arbiterText) { }

  /** Persists scores, weights and the valid repetitions of a case.
   * @param runId run identifier
   * @param item case data
   * @param scores case scores
   * @param weights case weights
   * @param repetitions valid repetitions, keyed by dimension name
   */
  default void saveCase(UUID runId, CalibrationCase item, Map<Dimension, Integer> scores,
      Map<Dimension, Integer> weights, List<Map<String, Integer>> repetitions) {
    saveCase(runId, item, scores, weights);
  }

  /** Persists modular scores, weights and the valid repetitions of a case.
   * @param runId run identifier
   * @param item case data
   * @param scores modular scores
   * @param weights modular weights
   * @param repetitions valid repetitions, keyed by dimension key
   */
  default void saveCaseModular(UUID runId, CalibrationCase item, Map<String, Integer> scores,
      Map<String, BigDecimal> weights, List<Map<String, Integer>> repetitions) {
    saveCaseModular(runId, item, scores, weights);
  }

  /** Loads the stored outputs that a derived run reuses instead of calling the
   * provider again. Empty for runs that have no parent.
   * @param runId derived run identifier
   * @return reusable cases keyed by the case identifier of this run's golden set
   */
  default Map<UUID, ReusedCase> loadReusedCases(UUID runId) {
    return Map.of();
  }
}

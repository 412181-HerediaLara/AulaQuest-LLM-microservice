package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.TeamSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.MemberReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Métricas de una corrida de calibración, por caso y dimensión.
 * @param runId corrida
 * @param metrics un ítem por caso y dimensión
 * @param team equipo que certificó la corrida; ausente si no usó equipo */
public record CalibrationMetricsResponse(
    @JsonProperty("run_id") UUID runId,
    List<MetricItem> metrics,
    @JsonInclude(JsonInclude.Include.NON_NULL) TeamRun team) {
  /** Copies metrics defensively. */
  public CalibrationMetricsResponse {
    metrics = List.copyOf(metrics);
  }

  /** Respuesta de una corrida sin equipo.
   * @param runIdParam corrida
   * @param metricsParam un ítem por caso y dimensión */
  public CalibrationMetricsResponse(UUID runIdParam, List<MetricItem> metricsParam) {
    this(runIdParam, metricsParam, null);
  }

  // Un ítem por caso y dimensión. modelScore es la nota del equipo (la de A en
  // una dimensión en duda); team trae lo que leyó cada miembro y es opcional.
  public record MetricItem(
      @JsonProperty("run_id") UUID runId,
      @JsonProperty("case_id") UUID caseId,
      @JsonProperty("subcriterion_id") UUID subcriterionId,
      @JsonProperty("human_score") BigDecimal humanScore,
      @JsonProperty("model_score") BigDecimal modelScore,
      @JsonProperty("absolute_error") BigDecimal absoluteError,
      BigDecimal threshold,
      String dimension,
      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean unstable,
      @JsonInclude(JsonInclude.Include.NON_NULL) TeamView team) {
  }

  // Cómo resolvió el equipo una dimensión de un caso: AGREED, ARBITER_A,
  // ARBITER_B o DOUBT. Con DOUBT no hay level ni score. El árbitro figura solo
  // si A y B difirieron de nivel.
  public record TeamView(
      String resolution,
      @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("reference_level") String referenceLevel,
      @JsonInclude(JsonInclude.Include.NON_NULL) String level,
      @JsonInclude(JsonInclude.Include.NON_NULL) Integer score,
      @JsonInclude(JsonInclude.Include.NON_NULL) Reading a,
      @JsonInclude(JsonInclude.Include.NON_NULL) Reading b,
      @JsonInclude(JsonInclude.Include.NON_NULL) Arbiter arbiter) {

    /** @param outcome lo que resolvió el equipo en una dimensión
     * @return su vista en el contrato, o nulo si no hay equipo */
    public static TeamView of(TeamDimensionOutcome outcome) {
      if (outcome == null) {
        return null;
      }
      return new TeamView(outcome.resolution().name(), wire(outcome.referenceLevel()), wire(outcome.level()),
          outcome.score(), Reading.of(outcome.a()), Reading.of(outcome.b()), Arbiter.of(outcome.arbiter()));
    }

    private static String wire(EvaluationLevel level) {
      return level == null ? null : level.wire();
    }
  }

  /** Lo que leyó un evaluador.
   * @param level bajo, medio o alto, en minúscula del contrato
   * @param score nota de 0 a 100
   * @param turn índice del turno citado
   * @param citation extracto del turno citado */
  public record Reading(String level, int score, int turn, String citation) {
    static Reading of(MemberReading reading) {
      return reading == null ? null
          : new Reading(reading.level().wire(), reading.score(), reading.turn(), reading.citation());
    }
  }

  /** Lo que decidió el árbitro.
   * @param decision CHOSEN o DOUBT
   * @param side A o B, si eligió
   * @param rule regla citada, si eligió
   * @param reason motivo, si declaró duda */
  public record Arbiter(
      String decision,
      @JsonInclude(JsonInclude.Include.NON_NULL) String side,
      @JsonInclude(JsonInclude.Include.NON_NULL) String rule,
      @JsonInclude(JsonInclude.Include.NON_NULL) String reason) {
    static Arbiter of(ArbiterReading reading) {
      return reading == null ? null
          : new Arbiter(reading.decision(), reading.side() == null ? null : reading.side().name(),
              reading.rule(), reading.reason());
    }
  }

  /** Equipo que certificó la corrida.
   * @param complete si estaban B y el árbitro
   * @param missing funciones sin asignar
   * @param doubtfulCases casos en que el equipo declaró duda
   * @param members modelo de cada miembro */
  public record TeamRun(
      boolean complete,
      List<String> missing,
      @JsonProperty("doubtful_cases") int doubtfulCases,
      Map<String, Member> members) {

    /** @param summary equipo guardado con la corrida
     * @return su vista en el contrato */
    public static TeamRun of(TeamSummary summary) {
      Map<String, Member> members = new java.util.LinkedHashMap<>();
      summary.models().forEach((role, model) -> members.put(role, new Member(model)));
      return new TeamRun(summary.complete(), summary.missing(), summary.doubtfulCases(), members);
    }
  }

  /** Un miembro del equipo.
   * @param modelId modelo que lo respondió */
  public record Member(@JsonProperty("model_id") String modelId) { }
}

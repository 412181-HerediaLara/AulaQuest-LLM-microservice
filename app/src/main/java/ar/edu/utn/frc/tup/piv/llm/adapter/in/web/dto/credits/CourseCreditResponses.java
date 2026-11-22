package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.PageInfo;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Contratos docentes allowlisted; no DTO ADMIN con campos ocultos. */
public final class CourseCreditResponses {

  /** Identificador de alumno en las respuestas docentes. */
  private static final String STUDENT_ID = "student_id";

  /** @param items alumnos de esta página
   * @param page posición y total del padrón filtrado */
  public record RosterPage(List<RosterStudent> items, PageInfo page) { }

  /** @param studentId identificador del alumno
   * @param record datos de créditos y actividad, si están disponibles */
  public record RosterStudent(@JsonProperty(STUDENT_ID) UUID studentId, Student record) { }
  private CourseCreditResponses() { }

  /** @param stats hechos físicos
   * @return importes y calidad, no un cargo estudiantil */
  public static Costs costs(CourseCreditReadModel.PhysicalStats stats) {
    return new Costs(stats.cost() == null ? null : EconomicMoney.format(stats.cost()),
        EconomicMoney.format(stats.knownCost()), stats.reportedAttempts(), stats.estimatedCosts(), stats.unknownCosts());
  }

  /** @param studentAccounts campo contractual
   * @param balance campo contractual
   * @param recordedTotals campo contractual
   * @param financialQuality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CourseFinance(@JsonProperty("student_accounts") long studentAccounts,
      @JsonProperty("balance") Map<String, CreditResponses.AdminAmount> balance,
      @JsonProperty("recorded_totals") Map<String, CreditResponses.AdminAmount> recordedTotals,
      @JsonProperty("financial_quality") CreditResponses.FinancialQuality financialQuality) { }

  /** @param costUsd campo contractual
   * @param knownCostUsd campo contractual
   * @param reportedAttempts campo contractual
   * @param estimatedCostAttempts campo contractual
   * @param unknownCostAttempts campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Costs(@JsonProperty("cost_usd") String costUsd,
      @JsonProperty("known_cost_usd") String knownCostUsd,
      @JsonProperty("reported_attempts") long reportedAttempts,
      @JsonProperty("estimated_cost_attempts") long estimatedCostAttempts,
      @JsonProperty("unknown_cost_attempts") long unknownCostAttempts) { }

  /** @param usage campo contractual
   * @param costs campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PhysicalStats(@JsonProperty("usage") CreditResponses.Usage usage,
      @JsonProperty("costs") Costs costs) { }

  /** @param key campo contractual
   * @param totals campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Group(@JsonProperty("key") String key,
      @JsonProperty("totals") PhysicalStats totals) { }

  /** @param totals campo contractual
   * @param domains campo contractual
   * @param timeseries campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PhysicalReport(@JsonProperty("totals") PhysicalStats totals,
      @JsonProperty("domains") List<Group> domains,
      @JsonProperty("timeseries") List<Group> timeseries) { }

  /** @param metadata campo contractual
   * @param financial campo contractual
   * @param physical campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CourseSummary(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      @JsonProperty("financial") CourseFinance financial,
      @JsonProperty("physical") PhysicalReport physical) { }

  /** @param summary resumen de la organización
   * @param physicalWithoutCohort actividad sin cohorte */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PlatformSummary(@JsonUnwrapped CourseSummary summary,
      @JsonProperty("physical_without_cohort") PhysicalStats physicalWithoutCohort) { }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param financial campo contractual
   * @param physical campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Student(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      @JsonProperty(STUDENT_ID) UUID studentId,
      @JsonUnwrapped CreditResponses.AdminFinance financial,
      @JsonProperty("physical") PhysicalReport physical) { }

  /** @param metadata campo contractual
   * @param items campo contractual
   * @param unconfirmedCandidates campo contractual
   * @param nextCursor campo contractual
   * @param coverage campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Students(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      @JsonProperty("items") List<Student> items,
      @JsonProperty("unconfirmed_candidates") int unconfirmedCandidates,
      @JsonProperty("next_cursor") String nextCursor,
      @JsonProperty("coverage") Map<String, String> coverage) { }

  /** @param studentId campo contractual
   * @param domain campo contractual
   * @param identity campo contractual
   * @param posting campo contractual
   * @param evidence campo contractual
   * @param source origen público de la entrada de créditos */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Movement(@JsonProperty(STUDENT_ID) UUID studentId,
      @JsonProperty("domain") String domain,
      @JsonUnwrapped CreditResponses.MovementIdentity identity,
      @JsonUnwrapped CreditResponses.AdminPosting posting,
      @JsonUnwrapped CreditResponses.MovementEvidence evidence,
      @JsonProperty("source") String source) { }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param view campo contractual
   * @param items campo contractual
   * @param coverage campo contractual
   * @param nextCursor campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record History(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      @JsonProperty(STUDENT_ID) UUID studentId,
      @JsonProperty("view") String view,
      @JsonProperty("items") List<Movement> items,
      @JsonProperty("coverage") Map<String, String> coverage,
      @JsonProperty("next_cursor") String nextCursor) { }
}

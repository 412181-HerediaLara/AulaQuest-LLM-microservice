package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Contratos docentes allowlisted; no DTO ADMIN con campos ocultos. */
public final class CourseCreditResponses {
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CourseFinance(long studentAccounts,
      Map<String, CreditResponses.AdminAmount> balance,
      Map<String, CreditResponses.AdminAmount> recordedTotals,
      CreditResponses.FinancialQuality financialQuality) { }

  /** @param costUsd campo contractual
   * @param knownCostUsd campo contractual
   * @param reportedAttempts campo contractual
   * @param estimatedCostAttempts campo contractual
   * @param unknownCostAttempts campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Costs(String costUsd,
      String knownCostUsd,
      long reportedAttempts,
      long estimatedCostAttempts,
      long unknownCostAttempts) { }

  /** @param usage campo contractual
   * @param costs campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record PhysicalStats(CreditResponses.Usage usage,
      Costs costs) { }

  /** @param key campo contractual
   * @param totals campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Group(String key,
      PhysicalStats totals) { }

  /** @param totals campo contractual
   * @param domains campo contractual
   * @param timeseries campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record PhysicalReport(PhysicalStats totals,
      List<Group> domains,
      List<Group> timeseries) { }

  /** @param metadata campo contractual
   * @param financial campo contractual
   * @param physical campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CourseSummary(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      CourseFinance financial,
      PhysicalReport physical) { }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param financial campo contractual
   * @param physical campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Student(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      UUID studentId,
      @JsonUnwrapped CreditResponses.AdminFinance financial,
      PhysicalReport physical) { }

  /** @param metadata campo contractual
   * @param items campo contractual
   * @param unconfirmedCandidates campo contractual
   * @param nextCursor campo contractual
   * @param coverage campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Students(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      List<Student> items,
      int unconfirmedCandidates,
      String nextCursor,
      Map<String, String> coverage) { }

  /** @param studentId campo contractual
   * @param domain campo contractual
   * @param identity campo contractual
   * @param posting campo contractual
   * @param evidence campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Movement(UUID studentId,
      String domain,
      @JsonUnwrapped CreditResponses.MovementIdentity identity,
      @JsonUnwrapped CreditResponses.AdminPosting posting,
      @JsonUnwrapped CreditResponses.MovementEvidence evidence) { }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param view campo contractual
   * @param items campo contractual
   * @param coverage campo contractual
   * @param nextCursor campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record History(@JsonUnwrapped CreditResponses.SummaryMetadata metadata,
      UUID studentId,
      String view,
      List<Movement> items,
      Map<String, String> coverage,
      String nextCursor) { }
}

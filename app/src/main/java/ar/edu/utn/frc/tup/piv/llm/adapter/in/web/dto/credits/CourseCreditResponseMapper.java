package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditRosterQuery;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.PageInfo;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Mismo cálculo que STUDENT/ADMIN, con exposición limitada a la cohorte. */
@Component
public final class CourseCreditResponseMapper {
  /** Conversión compartida sin precios recalculados. */
  private final CreditResponseMapper amounts;
  /** Cobertura explícita del listado y del histórico. */
  private static final Map<String, String> COVERAGE = Map.of(
      "students", "REGISTERED_CANDIDATES_CONFIRMED_BY_COURSES_NOT_FULL_ROSTER",
      "physical", "ALL_RECORDED_DOMAINS_AND_CREDENTIAL_SCOPES",
      "history", "CANONICAL_FINANCIAL_RECORDS_NOT_PHYSICAL_COSTS",
      "pagination", "PER_PAGE_MVCC_NOT_FROZEN_HISTORY");

  /** @param amountsParam conversión común */
  public CourseCreditResponseMapper(CreditResponseMapper amountsParam) {
    amounts = amountsParam;
  }

  /** @param result agregado USD canónico
   * @param query cohorte y período
   * @return créditos calculados después de sumar USD */
  public CourseCreditResponses.CourseSummary summary(CourseCreditReadModel result, CourseCreditQuery query) {
    return summary(result, query.course(), query.period());
  }

  /** @param result agregado USD de todas las cohortes
   * @param query período de la plataforma
   * @return la misma forma que una cohorte, sin cohorte */
  public CourseCreditResponses.PlatformSummary platform(CourseCreditReadModel.Platform result, PlatformCreditQuery query) {
    return new CourseCreditResponses.PlatformSummary(summary(result.summary(), null, query.period()),
        statistics(result.withoutCohort(), query.period()));
  }

  private CourseCreditResponses.CourseSummary summary(CourseCreditReadModel result, UUID course,
      ConsumptionFilter period) {
    var finance = result.financial();
    var synthetic = new CreditReadModel.Summary(new CreditReadModel.Account(course, null), result.asOf(),
        finance.finance(), result.physical().totals().usage());
    var converted = amounts.monetaryFinance(synthetic);
    var balance = new LinkedHashMap<>(converted.balance());
    balance.put("debt", CreditResponses.adminAmount(finance.debt(), RoundingMode.CEILING));
    balance.put("commitment_shortfall", CreditResponses.adminAmount(finance.shortfall(), RoundingMode.CEILING));
    return new CourseCreditResponses.CourseSummary(metadata(course, result.asOf()),
        new CourseCreditResponses.CourseFinance(finance.accounts(), Map.copyOf(balance), converted.recordedTotals(),
            converted.financialQuality()), physical(result.physical(), period));
  }

  /** @param result cuenta y estadísticas
   * @param query contexto autorizado
   * @return DTO docente sin origen administrativo */
  public CourseCreditResponses.Student student(CourseCreditReadModel.Student result, CourseCreditQuery query) {
    return new CourseCreditResponses.Student(metadata(query.course(), result.finance().asOf()), result.finance().account().student(),
        amounts.monetaryFinance(result.finance()), physical(result.physical(), query.period()));
  }

  /** @param result página verificada por Courses
   * @param query cohorte autorizada
   * @return alumnos incluso sin asignación cuando tienen consumo */
  public CourseCreditResponses.Students students(CourseCreditReadModel.Students result, CourseCreditQuery query) {
    return new CourseCreditResponses.Students(metadata(query.course(), result.asOf()),
        result.items().stream().map(row -> student(row, query)).toList(), result.unconfirmedCandidates(),
        result.nextCursor(), COVERAGE);
  }

  /** @param result filas con matrícula verificada
   * @param query cohorte y período
   * @param page opciones de la página
   * @return alumnos y total del padrón filtrado, sin nombres */
  public CourseCreditResponses.RosterPage roster(CourseCreditReadModel.RosterPage result,
      CourseCreditQuery query, CourseCreditRosterQuery page) {
    var rows = result.items().stream().map(row -> new CourseCreditResponses.RosterStudent(row.id(),
        row.record() == null ? null : student(row.record(), query))).toList();
    return new CourseCreditResponses.RosterPage(rows, PageInfo.of(page.page(), page.size(), result.total()));
  }

  /** @param result asientos o reservas
   * @param query alumno opcional
   * @return dominio solo si está acreditado */
  public static CourseCreditResponses.History history(CourseCreditReadModel.History result, CourseCreditQuery query) {
    var rows = result.items().stream().map(row -> {
      var movement = row.movement();
      return new CourseCreditResponses.Movement(row.student(), row.domain(),
          new CreditResponses.MovementIdentity(movement.id(), movement.kind(), movement.at()),
          CreditResponseMapper.monetaryPosting(movement),
          new CreditResponses.MovementEvidence(movement.quality(), movement.late(), movement.origin().attempt()),
          CreditResponseMapper.movementSource(movement.origin().source()));
    }).toList();
    return new CourseCreditResponses.History(metadata(query.course(), result.asOf()), query.student(),
        query.view().name(), rows, COVERAGE, result.nextCursor());
  }

  private static CourseCreditResponses.PhysicalReport physical(CourseCreditReadModel.PhysicalReport result,
      ConsumptionFilter period) {
    return new CourseCreditResponses.PhysicalReport(statistics(result.totals(), period),
        result.domains().stream().map(row -> new CourseCreditResponses.Group(row.key(), statistics(row.totals(), period))).toList(),
        result.timeseries().stream().map(row -> new CourseCreditResponses.Group(row.key(), statistics(row.totals(), period))).toList());
  }

  private static CourseCreditResponses.PhysicalStats statistics(CourseCreditReadModel.PhysicalStats result,
      ConsumptionFilter period) {
    return new CourseCreditResponses.PhysicalStats(CreditResponseMapper.physicalUsage(result.usage(), period),
        CourseCreditResponses.costs(result));
  }

  private static CreditResponses.SummaryMetadata metadata(UUID course, java.time.Instant at) {
    return new CreditResponses.SummaryMetadata(course, at, CreditResponseMapper.policy());
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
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
    var finance = result.financial();
    var synthetic = new CreditReadModel.Summary(new CreditReadModel.Account(query.course(), null), result.asOf(),
        finance.finance(), result.physical().totals().usage());
    var converted = amounts.monetaryFinance(synthetic);
    var balance = new LinkedHashMap<>(converted.balance());
    balance.put("debt", CreditResponses.adminAmount(finance.debt(), RoundingMode.CEILING));
    balance.put("commitment_shortfall", CreditResponses.adminAmount(finance.shortfall(), RoundingMode.CEILING));
    return new CourseCreditResponses.CourseSummary(metadata(query, result.asOf()),
        new CourseCreditResponses.CourseFinance(finance.accounts(), Map.copyOf(balance), converted.recordedTotals(),
            converted.financialQuality()), physical(result.physical(), query));
  }

  /** @param result cuenta y estadísticas
   * @param query contexto autorizado
   * @return DTO docente sin origen administrativo */
  public CourseCreditResponses.Student student(CourseCreditReadModel.Student result, CourseCreditQuery query) {
    return new CourseCreditResponses.Student(metadata(query, result.finance().asOf()), result.finance().account().student(),
        amounts.monetaryFinance(result.finance()), physical(result.physical(), query));
  }

  /** @param result página verificada por Courses
   * @param query cohorte autorizada
   * @return alumnos incluso sin asignación cuando tienen consumo */
  public CourseCreditResponses.Students students(CourseCreditReadModel.Students result, CourseCreditQuery query) {
    return new CourseCreditResponses.Students(metadata(query, result.asOf()),
        result.items().stream().map(row -> student(row, query)).toList(), result.unconfirmedCandidates(),
        result.nextCursor(), COVERAGE);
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
          new CreditResponses.MovementEvidence(movement.quality(), movement.late(), movement.origin().attempt()));
    }).toList();
    return new CourseCreditResponses.History(metadata(query, result.asOf()), query.student(),
        query.view().name(), rows, COVERAGE, result.nextCursor());
  }

  private static CourseCreditResponses.PhysicalReport physical(CourseCreditReadModel.PhysicalReport result,
      CourseCreditQuery query) {
    return new CourseCreditResponses.PhysicalReport(statistics(result.totals(), query),
        result.domains().stream().map(row -> new CourseCreditResponses.Group(row.key(), statistics(row.totals(), query))).toList(),
        result.timeseries().stream().map(row -> new CourseCreditResponses.Group(row.key(), statistics(row.totals(), query))).toList());
  }

  private static CourseCreditResponses.PhysicalStats statistics(CourseCreditReadModel.PhysicalStats result,
      CourseCreditQuery query) {
    return new CourseCreditResponses.PhysicalStats(CreditResponseMapper.physicalUsage(result.usage(), query.period()),
        CourseCreditResponses.costs(result));
  }

  private static CreditResponses.SummaryMetadata metadata(CourseCreditQuery query, java.time.Instant at) {
    return new CreditResponses.SummaryMetadata(query.course(), at, CreditResponseMapper.policy());
  }
}

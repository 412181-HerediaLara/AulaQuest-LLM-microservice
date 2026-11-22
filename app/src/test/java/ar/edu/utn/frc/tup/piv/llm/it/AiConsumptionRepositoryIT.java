package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Etapa 3 (3.1 y 3.2): agregaciones del consumo con Postgres real. */
@DisplayName("Consultas de consumo de IA sobre ai_call_log")
class AiConsumptionRepositoryIT extends AbstractIntegrationIT {

  private static final UUID COURSE_AI = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID COURSE_AI_2 = UUID.fromString("c0a80101-0000-4000-8000-000000000002");
  private static final UUID COURSE_NO_AI = UUID.fromString("c0a80101-0000-4000-8000-000000000003");

  @Autowired AiConsumptionQueryPort consumption;

  @BeforeEach
  void seed() {
    purgeCallLog(null);
    ownCourse(COURSE_AI);
    ownCourse(COURSE_AI_2);
    ownCourse(COURSE_NO_AI);
    // Dentro del rango 2026-10-01 a 2026-10-10.
    row("tutor", COURSE_AI, true, "2026-10-05T12:00:00Z", "OK", 100, 50, "1.00000000", 100, "m1");
    row("tutor", COURSE_AI, true, "2026-10-10T23:59:59Z", "PROVIDER_ERROR", 10, 0, "0", 300, "m2");
    row("evaluator", COURSE_AI_2, true, "2026-10-07T08:00:00Z", "OK", 200, 100, "2.50000000", 400, "m1");
    row("rag", COURSE_NO_AI, false, "2026-10-08T09:00:00Z", "OK", 30, 10, "4.00000000", 50, "m1");
    row("platform", null, null, "2026-10-09T10:00:00Z", "OK", 50, 20, "0.75000000", 80, "m1");
    row("unattributed", null, null, "2026-10-06T11:00:00Z", "OK", 5, 5, "0.25000000", 20, "m1");
    // Fuera del rango: el dia siguiente a "to" y el ultimo segundo del mes anterior.
    row("tutor", COURSE_AI, true, "2026-10-11T00:00:00Z", "OK", 1, 1, "9.00000000", 10, "m1");
    row("tutor", COURSE_AI, true, "2026-09-30T23:59:59Z", "OK", 1, 1, "7.00000000", 10, "m1");
  }

  private void row(
      String domain,
      UUID course,
      Boolean aiEnabled,
      String at,
      String outcome,
      int in,
      int out,
      String cost,
      long latency,
      String model) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts, organization_id)"
            + " values (?, 'TUTOR', 'acme', ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)",
        Timestamp.from(Instant.parse(at)),
        model,
        domain,
        course,
        aiEnabled,
        in,
        out,
        new BigDecimal(cost),
        latency,
        outcome,
        TestOrganization.ID);
  }

  private static ConsumptionFilter october(boolean includeNonAi) {
    return new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 10), includeNonAi);
  }

  @Test
  void persistedReportsSumKnownSubtotalsAndPartialTokensWithoutChangingUnknownRows() {
    for (String[] values : new String[][] {{"10", null, "0.50", "VALID"},
        {null, "2", null, "TIMEOUT"}, {"3", "4", "0.25", "FAILED"}}) {
      jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,"
          + "course_cohort_id,course_ai_enabled,input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
          + " values ('2026-10-06T12:00:00Z','TUTOR','synthetic-quality','quality-model','tutor',?,true,?,?,?,1,?,1)",
          COURSE_AI, values[0] == null ? null : Integer.valueOf(values[0]),
          values[1] == null ? null : Integer.valueOf(values[1]),
          values[2] == null ? null : new BigDecimal(values[2]), values[3]);
    }
    var model = consumption.byModel(october(false), AiCallDomain.TUTOR).stream()
        .filter(value -> "quality-model".equals(value.model())).findFirst().orElseThrow();
    assertThat(model.totals().calls()).isEqualTo(3);
    assertThat(model.totals().tokensIn()).isEqualTo(13);
    assertThat(model.totals().tokensOut()).isEqualTo(6);
    assertThat(model.totals().costUsd()).isEqualByComparingTo("0.75");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log"
        + " where provider = 'synthetic-quality' and cost_usd is null", Integer.class)).isEqualTo(1);
  }

  @Test
  void userReportBreaksAllocationTimestampTiesByIdRatherThanInsertionOrder() {
    var course = UUID.randomUUID();
    ownCourse(course);
    var student = UUID.randomUUID();
    var at = Timestamp.from(Instant.parse("2026-10-06T12:00:00Z"));
    // Insertar primero el id mayor: el orden de inserción no decide el último reparto.
    for (String[] allocation : new String[][] {
        {"ffffffff-ffff-4fff-8fff-ffffffffffff", "9"}, {"a0000000-0000-4000-8000-000000000001", "2"}}) {
      jdbc.update("insert into llm.student_ai_allocation"
          + "(id,course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
          + " values (?,?,?,?,'ADMIN_POOL',?,?,?)", UUID.fromString(allocation[0]), course, student,
          new BigDecimal(allocation[1]), UUID.randomUUID(), student, at);
    }
    var report = consumption.userPage(new ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery(
        ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole.STUDENT, course, true, 0, 100),
        Map.of(course, List.of(student)), Map.of()).items();
    assertThat(report).hasSize(1);
    assertThat(report.getFirst().allocatedUsd()).isEqualByComparingTo("9");
    assertThat(report.getFirst().calls()).isZero();
  }

  @Test
  void userTotalsKeepPartialTokensAndCountPhysicalAttemptsNotLogicalOperations() {
    var student = UUID.randomUUID();
    for (int i = 0; i < 2; i++) {
      jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,course_cohort_id,"
          + "user_id,input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
          + " values (clock_timestamp(),'TUTOR','synthetic','model','tutor',?,?,7,null,null,1,'UNKNOWN',1)",
          COURSE_AI, student);
    }
    var result = consumption.userPage(new ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery(
        ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole.STUDENT, COURSE_AI, true, 0, 100),
        Map.of(COURSE_AI, List.of(student)), Map.of()).items();
    var user = result.stream().filter(item -> item.userId().equals(student)).findFirst().orElseThrow();
    assertThat(user.tokens()).isEqualTo(14);
    assertThat(user.calls()).isEqualTo(2);
    assertThat(user.consumedUsd()).isZero();
  }

  @Test
  @DisplayName("Escenario 3: el curso sin IA no suma por defecto y el consumo sin curso de la organización siempre aparece")
  void defaultFilterLeavesOutCoursesWithoutAiButKeepsPlatformConsumption() {
    ConsumptionTotals totals = consumption.totals(october(false));

    assertThat(totals.calls()).isEqualTo(5);
    assertThat(totals.tokensIn()).isEqualTo(365);
    assertThat(totals.tokensOut()).isEqualTo(175);
    assertThat(totals.costUsd()).isEqualByComparingTo("4.5");
  }

  @Test
  @DisplayName("Escenario 2: con include_non_ai=true aparece el curso sin IA")
  void includingCoursesWithoutAiAddsThem() {
    ConsumptionTotals totals = consumption.totals(october(true));

    assertThat(totals.calls()).isEqualTo(6);
    assertThat(totals.costUsd()).isEqualByComparingTo("8.5");
  }

  @Test
  @DisplayName("Los dos extremos del rango son inclusivos y el resto queda afuera")
  void bothEndsOfTheRangeAreInclusive() {
    var lastDayOnly =
        consumption.totals(
            new ConsumptionFilter(LocalDate.of(2026, 10, 10), LocalDate.of(2026, 10, 10), false));
    var nextDay =
        consumption.totals(
            new ConsumptionFilter(LocalDate.of(2026, 10, 11), LocalDate.of(2026, 10, 11), false));

    assertThat(lastDayOnly.calls()).isEqualTo(1);
    assertThat(nextDay.calls()).isEqualTo(1);
    assertThat(nextDay.costUsd()).isEqualByComparingTo("9");
  }

  @Test
  @DisplayName("CA1: los dominios salen ordenados por costo descendente")
  void domainsAreOrderedByCostDescending() {
    var domains = consumption.byDomain(october(false));

    assertThat(domains).extracting(DomainConsumption::domain)
        .containsExactly("evaluator", "tutor", "platform", "unattributed");
    var tutor = domains.get(1);
    assertThat(tutor.totals().calls()).isEqualTo(2);
    assertThat(tutor.errors()).isEqualTo(1);
    assertThat(tutor.avgLatencyMs()).isEqualTo(200.0);
    assertThat(tutor.avgCostPerCallUsd()).isEqualByComparingTo("0.5");
  }

  @Test
  @DisplayName("CA4: la suma de los dominios coincide con el total del mismo rango, al decimal exacto")
  void domainsAddUpToTheTotalOfTheSameRange() {
    for (boolean includeNonAi : new boolean[] {false, true}) {
      var filter = october(includeNonAi);
      BigDecimal sum =
          consumption.byDomain(filter).stream()
              .map(d -> d.totals().costUsd())
              .reduce(BigDecimal.ZERO, BigDecimal::add);
      long calls = consumption.byDomain(filter).stream().mapToLong(d -> d.totals().calls()).sum();

      assertThat(sum).isEqualByComparingTo(consumption.totals(filter).costUsd());
      assertThat(calls).isEqualTo(consumption.totals(filter).calls());
    }
  }

  @Test
  @DisplayName("CA2: el detalle de un dominio trae un item por modelo, ordenado por costo")
  void domainDetailListsOneItemPerModel() {
    var models = consumption.byModel(october(false), AiCallDomain.TUTOR);

    assertThat(models).extracting(ModelConsumption::model).containsExactly("m1", "m2");
    assertThat(models.get(0).totals().costUsd()).isEqualByComparingTo("1");
    assertThat(models.get(1).errors()).isEqualTo(1);
    assertThat(consumption.byModel(october(false), AiCallDomain.GENERATOR)).isEmpty();
  }

  @Test
  @DisplayName("Un rango sin consumo devuelve ceros y listas vacias, no nulos")
  void anEmptyRangeReturnsZeros() {
    var empty = new ConsumptionFilter(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31), true);

    assertThat(consumption.totals(empty).calls()).isZero();
    assertThat(consumption.totals(empty).costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(consumption.byDomain(empty)).isEmpty();
  }

  @Test
  @DisplayName("CA5: los resultados no tienen ningun campo de alumno, curso ni contenido")
  void resultsCarryNoUserCourseOrContent() {
    var names = new java.util.ArrayList<String>();
    for (Class<?> type :
        new Class<?>[] {
          ConsumptionTotals.class, DomainConsumption.class, ModelConsumption.class
        }) {
      for (var component : type.getRecordComponents()) {
        names.add(component.getName().toLowerCase(java.util.Locale.ROOT));
      }
    }

    assertThat(names)
        .noneMatch(
            name ->
                name.contains("user")
                    || name.contains("learner")
                    || name.contains("student")
                    || name.contains("course")
                    || name.contains("prompt")
                    || name.contains("text"));
  }
}

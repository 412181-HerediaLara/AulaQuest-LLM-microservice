package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * El informe del admin incluye el consumo sin curso de su organización, sin abrir los cursos sin
 * dueño, los ajenos ni el consumo que no tiene organización.
 */
class AiConsumptionPlatformRowsIT extends AbstractIntegrationIT {

  private static final Instant AT = Instant.parse("2031-03-10T12:00:00Z");
  private static final LocalDate DAY = AT.atZone(ZoneOffset.UTC).toLocalDate();

  @Autowired private AiConsumptionQueryPort repository;

  @BeforeEach
  void clean() {
    jdbc.update("delete from llm.ai_call_log where occurred_at = ?", Timestamp.from(AT));
  }

  @Test
  @DisplayName("Suma el consumo sin curso de la organización y el del curso propio, no el de un curso sin dueño")
  void platformConsumptionIsReportedButUnownedCoursesStayHidden() {
    withoutAutoCourseOwnership("ai_call_log");
    UUID owned = UUID.randomUUID();
    ownCourse(owned);
    call(null, null, TestOrganization.ID);
    call(null, owned, null);
    call(null, UUID.randomUUID(), null);

    assertThat(repository.totals(new ConsumptionFilter(DAY, DAY, false)).calls()).isEqualTo(2);
  }

  @Test
  @DisplayName("Recupera consumo histórico cuando se confirma el dueño, con aislamiento de organización")
  void historicalConsumptionIsVisibleOnlyToTheConfirmedOwner() {
    // Las filas históricas tienen que quedar sin dueño hasta que el test lo confirme.
    withoutAutoCourseOwnership("ai_call_log");
    UUID recovered = UUID.randomUUID();
    UUID foreign = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    jdbc.update(INSERT, Timestamp.from(AT), student, recovered, BigDecimal.ONE, null);
    jdbc.update(INSERT, Timestamp.from(AT), student, foreign, BigDecimal.ONE, null);
    call(null, UUID.randomUUID(), null);
    assertThat(repository.totals(new ConsumptionFilter(DAY, DAY, false)).calls()).isZero();

    ownCourse(recovered);
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        foreign, UUID.randomUUID());

    var result = repository.totals(new ConsumptionFilter(DAY, DAY, false));
    assertThat(result.calls()).isEqualTo(1);
    assertThat(result.costUsd()).isEqualByComparingTo("1");
    assertThat(repository.userPage(new UserQuery(ConsumptionRole.STUDENT, recovered, false, 0, 100),
        Map.of(recovered, List.of(student)), Map.of()).items())
        .extracting(UserConsumption::userId)
        .containsExactly(student);
    assertThat(repository.userPage(new UserQuery(ConsumptionRole.STUDENT, foreign, false, 0, 100),
        Map.of(foreign, List.of(student)), Map.of()).items())
        .isEmpty();
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where occurred_at=? and organization_id is null",
        Long.class, Timestamp.from(AT))).isEqualTo(3);
  }

  @Test
  @DisplayName("El consumo sin curso no aparece en el informe por usuario")
  void platformConsumptionNeverReachesTheUserReport() {
    UUID platformUser = UUID.randomUUID();
    call(platformUser, null, TestOrganization.ID);

    assertThat(repository.totals(new ConsumptionFilter(DAY, DAY, false)).calls()).isEqualTo(1);
    assertThat(repository.userCandidateCourses(new UserQuery(ConsumptionRole.STUDENT, null, false, 0, 100)))
        .isEmpty();
  }

  @Test
  @DisplayName("El consumo sin organización no es de nadie: no aparece en ningún informe")
  void usageWithoutOrganizationIsReportedToNobody() {
    UUID platformUser = UUID.randomUUID();
    call(platformUser, null, null);

    assertThat(jdbc.queryForObject(
            "select count(*) from llm.ai_call_log where occurred_at = ? and organization_id is null",
            Long.class, Timestamp.from(AT)))
        .isEqualTo(1);
    assertThat(repository.totals(new ConsumptionFilter(DAY, DAY, false)).calls()).isZero();
    assertThat(repository.userCandidateCourses(new UserQuery(ConsumptionRole.STUDENT, null, false, 0, 100)))
        .isEmpty();
  }

  private static final String INSERT =
      "insert into llm.ai_call_log (occurred_at, user_id, function_key, provider, model, domain,"
          + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms,"
          + " outcome, attempts, organization_id)"
          + " values (?, ?, 'TUTOR', 'fake', 'm1', 'tutor', ?, true, 1, 1, ?, 1, 'OK', 1, ?)";

  private void call(UUID user, UUID course, UUID organization) {
    jdbc.update(INSERT, Timestamp.from(AT), user, course, new BigDecimal("1"), organization);
  }
}

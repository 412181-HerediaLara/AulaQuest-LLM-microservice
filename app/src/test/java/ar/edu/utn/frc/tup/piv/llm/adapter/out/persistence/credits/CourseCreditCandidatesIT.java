package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** AC-17: quien solo gastó con su propia key no es una cuenta candidata del curso. */
@Transactional
class CourseCreditCandidatesIT extends AbstractIntegrationIT {
  private static final String PROVIDER = "course-credit-candidates";

  private final UUID course = UUID.randomUUID();
  private final UUID platformUser = UUID.randomUUID();
  private final UUID studentKeyUser = UUID.randomUUID();
  private final UUID userKeyUser = UUID.randomUUID();

  @BeforeEach
  void seed() {
    ownCourse(course);
    purgeCallLog("provider = ?", PROVIDER);
    call(platformUser, null);
    call(studentKeyUser, "STUDENT");
    call(userKeyUser, "USER");
  }

  private void call(UUID user, String scope) {
    jdbc.update("insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
        + " course_cohort_id, user_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
        + " attempts, credential_id, credential_scope) values (?, ?, 'TUTOR', ?, 'm1', 'tutor', ?, ?, true, 10, 10, ?, 1, 'OK', 1, ?,"
        + " ?::llm.provider_credential_scope)",
        Timestamp.from(Instant.now()), TestOrganization.ID, PROVIDER, course, user, new BigDecimal("1.00"), UUID.randomUUID(),
        scope);
  }

  @Test
  void onlyPlatformFundedCallersBecomeCandidates() {
    List<UUID> candidates = new NamedParameterJdbcTemplate(jdbc).query(CourseCreditSql.CANDIDATES,
        new MapSqlParameterSource("course", course), (rs, row) -> rs.getObject("student_id", UUID.class));

    assertThat(candidates).containsExactly(platformUser);
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id = ?",
        Integer.class, course)).as("the physical activity keeps every call").isEqualTo(3);
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * V221 reasigna lo que dependía del dueño simbólico de plataforma: los trabajos de autoría
 * institucional que tenían como curso el UUID nulo pasan a la organización, y las corridas
 * institucionales sin organización toman la de su key o la de los datos existentes.
 */
class LegacyPlatformRowsMigrationIT extends AbstractIntegrationIT {
  private static final UUID PLATFORM_SCOPE = new UUID(0L, 0L);

  @Test
  void authoringJobsOwnedByTheSymbolicPlatformCourseMoveToTheOrganization() throws IOException {
    UUID job = UUID.randomUUID();
    // Estado previo al PR: sin organización y con el curso simbólico (el trigger de test no lo registra).
    jdbc.execute("alter table llm.evaluator_authoring_jobs disable trigger a_it_register_course");
    jdbc.execute("alter table llm.evaluator_authoring_jobs disable trigger zz_require_organization_id");
    try {
      jdbc.update("insert into llm.evaluator_authoring_jobs (id, course_cohort_id, kind, status, idempotency_key,"
          + " request_hash, organization_id) values (?, ?, 'PROMPT_DRAFT', 'QUEUED', gen_random_uuid(), 'h', null)",
          job, PLATFORM_SCOPE);
    } finally {
      jdbc.execute("alter table llm.evaluator_authoring_jobs enable trigger zz_require_organization_id");
      jdbc.execute("alter table llm.evaluator_authoring_jobs enable trigger a_it_register_course");
    }
    try {
      jdbc.execute(statement("UPDATE llm.evaluator_authoring_jobs"));

      assertThat(jdbc.queryForObject("select course_cohort_id from llm.evaluator_authoring_jobs where id = ?",
          UUID.class, job)).isEqualTo(TestOrganization.ID);
      assertThat(jdbc.queryForObject("select organization_id from llm.evaluator_authoring_jobs where id = ?",
          UUID.class, job)).isEqualTo(TestOrganization.ID);
    } finally {
      jdbc.update("delete from llm.evaluator_authoring_jobs where id = ?", job);
    }
  }

  @Test
  void noInstitutionalRunKeepsAnEmptyOrganizationAfterTheStatement() throws IOException {
    jdbc.execute(statement("UPDATE llm.calibration_runs r"));

    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_runs where organization_id is null"
        + " and stage = 'PLATFORM' and course_id is null", Long.class)).isZero();
  }

  /** Una sentencia de V221, con el placeholder de Flyway reemplazado por la organización de test. */
  private static String statement(String start) throws IOException {
    var resources = new PathMatchingResourcePatternResolver()
        .getResources("classpath:db/migration/V221__organization_owns_institutional_content.sql");
    assertThat(resources).hasSize(1);
    String sql = resources[0].getContentAsString(StandardCharsets.UTF_8);
    var found = Pattern.compile(Pattern.quote(start) + "[^;]*;").matcher(sql);
    assertThat(found.find()).as(start).isTrue();
    return found.group().replace("${existing_data_organization_id}", TestOrganization.ID.toString());
  }
}

package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookCourseSettings;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookInstitutionSettings;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookKeyPreference;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseBounds;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionDefaults;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V328 guarda qué key eligió cada alumno en cada curso; V329, el tope diario
 * con la key propia de la organización (300 si ya estaba guardada) y del curso. */
class FlywayV328NotebookKeyChoiceTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;

  @Test
  void theChoiceAndTheOwnKeyCeilingAreSavedAndReadBack() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      var flyway = Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true)
          .placeholders(Map.of("existing_data_organization_id", DEFAULT_ORG.toString()));
      flyway.target("327").load().migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      UUID saved = UUID.randomUUID();
      jdbc.update("insert into llm.notebook_platform_settings (organization_id, notebook_enabled,"
          + " student_key_enabled, interaction_period, reset_day, reset_hour, reset_minute, interaction_limit,"
          + " max_files, max_file_bytes, ceiling_daily, ceiling_weekly, ceiling_monthly, ceiling_max_files,"
          + " ceiling_file_bytes, updated_by) values (?, true, true, 'DAILY', null, 0, 0, 10, 5, ?, 100, 100, 100,"
          + " 5, ?, ?)", saved, MB, 24 * MB, UUID.randomUUID());
      flyway.target("latest").load().migrate();

      // V329: una organización que ya había guardado queda en 300.
      assertThat(jdbc.queryForObject("select student_key_daily_limit from llm.notebook_platform_settings"
          + " where organization_id = ?", Integer.class, saved)).isEqualTo(300);
      assertThatThrownBy(() -> jdbc.update("update llm.notebook_platform_settings set student_key_daily_limit = 0"))
          .isInstanceOf(DataAccessException.class);

      choices(jdbc);
      institution(jdbc);
      course(jdbc);
    }
  }

  private static void choices(JdbcTemplate jdbc) {
    var preferences = new JdbcNotebookKeyPreference(jdbc);
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    assertThat(preferences.find(org, course, student)).isEmpty();
    preferences.save(org, course, student, NotebookKeySource.COURSE);
    preferences.save(org, course, student, NotebookKeySource.COURSE);
    assertThat(preferences.find(org, course, student)).contains(NotebookKeySource.COURSE);
    preferences.save(org, course, student, NotebookKeySource.STUDENT);
    assertThat(preferences.find(org, course, student)).contains(NotebookKeySource.STUDENT);
    // Otra organización u otro curso no ven la elección.
    assertThat(preferences.find(UUID.randomUUID(), course, student)).isEmpty();
    assertThat(preferences.find(org, UUID.randomUUID(), student)).isEmpty();
    assertThat(jdbc.queryForObject("select count(*) from llm.notebook_key_preference", Integer.class)).isEqualTo(1);
    assertThatThrownBy(() -> jdbc.update("insert into llm.notebook_key_preference (organization_id,"
        + " course_cohort_id, student_id, key_source) values (?, ?, ?, 'TEACHER')", org, course, UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
  }

  private static void institution(JdbcTemplate jdbc) {
    var settings = new JdbcNotebookInstitutionSettings(jdbc, new NotebookInstitutionDefaults(
        new NotebookCourseBounds(new NotebookFileLimits(20 * MB, 10), new NotebookFileLimits(24 * MB, 50),
            Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 200, InteractionPeriod.MONTHLY, 800),
            Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000)),
        true, 250));
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, org);
    assertThat(settings.forCourse(course).switches().studentKeyDailyLimit()).isEqualTo(250);
    var fallback = settings.forCourse(course);
    var policy = new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(true, true, 750),
        fallback.defaults(), fallback.reset(), fallback.bounds());
    settings.save(org, policy, UUID.randomUUID(), false);
    assertThat(settings.forCourse(course).switches().studentKeyDailyLimit()).isEqualTo(750);
    // Un pedido sin el tope que leyó otro valor no pisa el que está en la fila.
    var stale = new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(false, true, 300),
        fallback.defaults(), fallback.reset(), fallback.bounds());
    var kept = settings.save(org, stale, UUID.randomUUID(), true);
    assertThat(kept.policy().switches().studentKeyDailyLimit()).isEqualTo(750);
    assertThat(kept.policy().switches().notebookEnabled()).isFalse();
  }

  private static void course(JdbcTemplate jdbc) {
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.organizationFilter()).thenReturn(org);
    when(organizations.organizationForWrite()).thenReturn(org);
    var settings = new JdbcNotebookCourseSettings(jdbc, organizations);
    var overrides = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, null),
        NotebookInteractionRule.Overrides.NONE, new NotebookCourseExtras(null, null, null, null, null, 40));
    assertThat(settings.save(course, overrides, UUID.randomUUID()).overrides().extras().studentKeyDailyLimit())
        .isEqualTo(40);
    var back = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, null),
        NotebookInteractionRule.Overrides.NONE, NotebookCourseExtras.NONE);
    settings.save(course, back, UUID.randomUUID());
    assertThat(settings.find(course)).hasValueSatisfying(
        stored -> assertThat(stored.overrides().extras().studentKeyDailyLimit()).isNull());
  }
}

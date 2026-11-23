package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookInstitutionSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseBounds;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionDefaults;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V303: una fila por organización con lo que fija el ADMIN del cuaderno; el
 * adapter la guarda, la vuelve a leer y la aplica a los cursos de esa organización. */
class FlywayV303NotebookPlatformSettingsTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final String INSERT = "insert into llm.notebook_platform_settings (organization_id,"
      + " notebook_enabled, student_key_enabled, interaction_period, reset_day, reset_hour, reset_minute,"
      + " interaction_limit, max_files, max_file_bytes, ceiling_daily, ceiling_weekly,"
      + " ceiling_monthly, ceiling_max_files, ceiling_file_bytes, updated_by)"
      + " values (?, true, false, ?, ?, ?, 0, 10, 5, ?, 100, 100, 100, ?, ?, ?)";

  @Test
  void theTableKeepsTheAdminValuesAndRejectsInconsistentRows() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true)
          .placeholders(Map.of("existing_data_organization_id", DEFAULT_ORG.toString()))
          .load().migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));

      UUID admin = UUID.randomUUID();
      assertRejected("día en un reinicio diario", () -> row(jdbc, "DAILY", 1, 0, admin));
      assertRejected("día 8 de la semana", () -> row(jdbc, "WEEKLY", 8, 0, admin));
      // V306: del 1 al 31; el 32 no existe en ningún mes.
      assertRejected("día 32 del mes", () -> row(jdbc, "MONTHLY", 32, 0, admin));
      row(jdbc, "MONTHLY", 31, 0, admin);
      assertRejected("hora 24", () -> row(jdbc, "MONTHLY", 0, 24, admin));
      assertRejected("techo de tamaño sobre el multipart", () -> jdbc.update(INSERT, UUID.randomUUID(), "DAILY",
          null, 0, MB, 5, 26 * MB, admin));
      assertRejected("techo de archivos debajo del valor", () -> jdbc.update(INSERT, UUID.randomUUID(), "DAILY",
          null, 0, MB, 4, 24 * MB, admin));
      row(jdbc, "MONTHLY", 0, 23, admin);

      var settings = new JdbcNotebookInstitutionSettings(jdbc, new NotebookInstitutionDefaults(
          new NotebookCourseBounds(new NotebookFileLimits(20 * MB, 10), new NotebookFileLimits(24 * MB, 50),
              Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 200, InteractionPeriod.MONTHLY, 800),
              Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000,
                  InteractionPeriod.MONTHLY, 3000)), false));
      UUID org = UUID.randomUUID();
      UUID course = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, org);
      assertThat(settings.forCourse(course).switches().notebookEnabled()).isTrue();

      var policy = new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(false, true),
          new NotebookCoursePolicy(new NotebookFileLimits(10 * MB, 5), new NotebookInteractionRule(150,
              InteractionPeriod.WEEKLY)), new NotebookResetTime(3, 8, 30),
          new NotebookInstitutionPolicy.Bounds(new NotebookFileLimits(24 * MB, 20),
              Map.of(InteractionPeriod.DAILY, 50, InteractionPeriod.WEEKLY, 300, InteractionPeriod.MONTHLY, 900),
              Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 150, InteractionPeriod.MONTHLY, 800)));
      var saved = settings.save(org, policy, admin, false);
      assertThat(saved.policy()).isEqualTo(policy);
      assertThat(saved.updatedAt()).isNotNull();
      assertThat(settings.find(org)).hasValueSatisfying(found -> assertThat(found.policy()).isEqualTo(policy));
      assertThat(settings.forCourse(course)).isEqualTo(policy);
      // Guardar de nuevo reemplaza la fila.
      var open = new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(true, true), policy.defaults(),
          policy.reset(), policy.bounds());
      settings.save(org, open, admin, false);
      assertThat(settings.forCourse(course).switches().notebookEnabled()).isTrue();
      assertThat(jdbc.queryForObject("select count(*) from llm.notebook_platform_settings where organization_id = ?",
          Integer.class, org)).isEqualTo(1);
      assertThat(settings.customizedCourses(org)).isEmpty();
    }
  }

  private static void row(JdbcTemplate jdbc, String period, Integer day, int hour, UUID admin) {
    jdbc.update(INSERT, UUID.randomUUID(), period, day, hour, MB, 5, 24 * MB, admin);
  }

  private static void assertRejected(String why, Runnable action) {
    assertThatThrownBy(action::run).as(why).isInstanceOf(DataAccessException.class);
  }
}

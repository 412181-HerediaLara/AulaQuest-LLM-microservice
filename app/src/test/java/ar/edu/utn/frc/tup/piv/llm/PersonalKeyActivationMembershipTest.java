package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PersonalKeyActivationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PersonalKeyMembershipRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Baja por membresía (L11): la baja lógica deja la fila con la causa y escribe AUTO_DEACTIVATED una sola vez. */
class PersonalKeyActivationMembershipTest {
  private static final UUID ORG = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final String TABLE = "llm.personal_key_course_activation";
  private static final String EVENTS = "llm.personal_key_activation_events";
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private PersonalKeyActivationRepository repository;
  private PersonalKeyMembershipRepository membership;
  private UUID course;

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
    postgres.start();
    Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .load().migrate();
    jdbc = new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @BeforeEach
  void registerCourse() {
    repository = new PersonalKeyActivationRepository(jdbc);
    membership = new PersonalKeyMembershipRepository(jdbc);
    course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, ORG);
  }

  @Test
  void deactivatingByMembershipKeepsRowsWithTheCauseAndWritesOneEventEach() {
    UUID teacher = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    UUID otherCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", otherCourse, ORG);
    repository.put(teacher, course, PersonalKeyUse.GENERATOR, model(teacher));
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    repository.put(other, course, PersonalKeyUse.AGENT, model(other));
    repository.put(teacher, otherCourse, PersonalKeyUse.GENERATOR, model(teacher));

    assertThat(membership.deactivateByMembership(teacher, course, "PROFESSOR_UNASSIGNED")).isEqualTo(2);
    assertThat(membership.deactivateByMembership(teacher, course, "PROFESSOR_UNASSIGNED"))
        .as("el mismo evento dos veces no vuelve a registrar nada").isZero();

    assertThat(rows(course)).hasSize(3);
    assertThat(jdbc.queryForList("select deactivation_reason from " + TABLE + " where not enabled"
        + " and course_cohort_id = ?", String.class, course)).containsExactly("PROFESSOR_UNASSIGNED",
        "PROFESSOR_UNASSIGNED");
    assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where not enabled and deactivated_by = ?"
        + " and deactivated_at is not null", Integer.class, teacher)).isEqualTo(2);
    assertThat(events(course)).filteredOn("AUTO_DEACTIVATED"::equals).hasSize(2);
    assertThat(jdbc.queryForObject("select count(distinct reason) from " + EVENTS + " where event_type"
        + " = 'AUTO_DEACTIVATED' and course_cohort_id = ?", Integer.class, course)).isEqualTo(1);
    assertThat(repository.findAll(course)).extracting(found -> found.owner()).containsExactly(other);
    assertThat(enabledRows(otherCourse)).isEqualTo(1);
  }

  @Test
  void listEnabledSkipsDeactivatedAndDeactivateEnabledIsIdempotent() {
    UUID teacher = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.GENERATOR, model(teacher));
    var enabled = membership.listEnabled().stream().filter(found -> found.course().equals(course)).toList();
    assertThat(enabled).hasSize(1);
    assertThat(enabled.get(0).owner()).isEqualTo(teacher);
    assertThat(enabled.get(0).organization()).isEqualTo(ORG);

    assertThat(membership.deactivateEnabled(enabled.get(0).id(), "MEMBERSHIP_LOST")).isTrue();
    assertThat(membership.deactivateEnabled(enabled.get(0).id(), "MEMBERSHIP_LOST")).isFalse();

    assertThat(membership.listEnabled()).noneMatch(found -> found.course().equals(course));
    assertThat(rows(course)).hasSize(1);
    assertThat(events(course)).containsExactly("ACTIVATED", "AUTO_DEACTIVATED");
  }

  @Test
  void deactivateEnabledSkipsARowAnotherTransactionHasLocked() throws Exception {
    UUID teacher = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.GENERATOR, model(teacher));
    UUID id = membership.listEnabled().stream().filter(found -> found.course().equals(course)).findFirst()
        .orElseThrow().id();
    try (var other = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
        postgres.getPassword())) {
      other.setAutoCommit(false);
      try (var lock = other.prepareStatement("select 1 from " + TABLE + " where id = ? for update")) {
        lock.setObject(1, id);
        lock.executeQuery();
        assertThat(membership.deactivateEnabled(id, "MEMBERSHIP_LOST")).as("la toma otro: se saltea").isFalse();
      } finally {
        other.rollback();
      }
    }
    assertThat(enabledRows(course)).isEqualTo(1);
    assertThat(membership.deactivateEnabled(id, "MEMBERSHIP_LOST")).isTrue();
  }

  private static List<String> events(UUID course) {
    return jdbc.queryForList("select event_type from " + EVENTS + " where course_cohort_id = ?"
        + " order by occurred_at, id", String.class, course);
  }

  private static List<Map<String, Object>> rows(UUID course) {
    return jdbc.queryForList("select * from " + TABLE + " where course_cohort_id = ?", course);
  }

  private static int enabledRows(UUID course) {
    return jdbc.queryForObject("select count(*) from " + TABLE + " where course_cohort_id = ? and enabled",
        Integer.class, course);
  }

  private static UUID key(UUID owner) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?, ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, owner, owner, ORG);
  }

  private static UUID model(UUID owner) {
    return deployment(key(owner));
  }

  private static UUID deployment(UUID key) {
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities) values (?, ?, 'fake', '1', ?, '1', '{}'::jsonb)",
        deployment, key, "m" + deployment);
    return deployment;
  }
}

package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PersonalKeyActivationRepository;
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

/** Baja lógica de las activaciones (M4): desactivar, reactivar, reemplazar y limpiar por key o modelo quitado no
 * borran filas, dejan quién, cuándo y por qué, y escriben su evento. Las lecturas solo ven las habilitadas. */
class PersonalKeyActivationSoftDeleteTest {
  private static final UUID ORG = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final String TABLE = "llm.personal_key_course_activation";
  private static final String EVENTS = "llm.personal_key_activation_events";
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private PersonalKeyActivationRepository repository;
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
    course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, ORG);
  }

  @Test
  void deactivateKeepsTheRowWithWhoWhenAndWhyAndWritesTheEvent() {
    UUID teacher = UUID.randomUUID();
    UUID model = model(teacher);
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model);

    assertThat(repository.delete(course, PersonalKeyUse.TUTOR, teacher)).isTrue();
    assertThat(repository.delete(course, PersonalKeyUse.TUTOR, teacher)).as("ya no hay habilitada").isFalse();

    assertThat(repository.find(course, PersonalKeyUse.TUTOR, teacher)).isEmpty();
    assertThat(repository.findAll(course)).isEmpty();
    var row = jdbc.queryForMap("select enabled, deactivated_by, deactivation_reason, deactivated_at is not null done"
        + " from " + TABLE + " where course_cohort_id = ?", course);
    assertThat(row).containsEntry("enabled", false).containsEntry("deactivated_by", teacher)
        .containsEntry("deactivation_reason", "DEACTIVATED_BY_USER").containsEntry("done", true);
    assertThat(events(course)).containsExactly("ACTIVATED", "DEACTIVATED");
  }

  @Test
  void reactivatingTheSameOwnerCreatesANewRowAndLeavesTheDeactivatedOne() {
    UUID teacher = UUID.randomUUID();
    UUID model = model(teacher);
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model);
    repository.delete(course, PersonalKeyUse.TUTOR, teacher);

    repository.put(teacher, course, PersonalKeyUse.TUTOR, model);

    assertThat(rows(course)).hasSize(2);
    assertThat(enabledRows(course)).isEqualTo(1);
    assertThat(repository.find(course, PersonalKeyUse.TUTOR, teacher)).isPresent();
    assertThat(events(course)).containsExactly("ACTIVATED", "DEACTIVATED", "ACTIVATED");
  }

  @Test
  void replacementByAnotherTeacherDeactivatesTheOldRowAndCreatesANewOne() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    repository.put(first, course, PersonalKeyUse.TUTOR, model(first));

    repository.put(second, course, PersonalKeyUse.TUTOR, model(second));

    assertThat(rows(course)).hasSize(2);
    assertThat(repository.find(course, PersonalKeyUse.TUTOR, null)).get()
        .satisfies(found -> assertThat(found.owner()).isEqualTo(second));
    var old = jdbc.queryForMap("select enabled, deactivated_by, deactivation_reason from " + TABLE
        + " where owner_user_id = ?", first);
    assertThat(old).containsEntry("enabled", false).containsEntry("deactivated_by", second)
        .containsEntry("deactivation_reason", "REPLACED_BY_NEW_ACTIVATION");
    assertThat(events(course)).containsExactly("ACTIVATED", "REPLACED", "ACTIVATED");
    assertThat(jdbc.queryForObject("select owner_user_id from " + EVENTS + " where course_cohort_id = ?"
        + " and event_type = 'REPLACED'", UUID.class, course)).isEqualTo(first);
  }

  @Test
  void putOfTheSameModelByTheSameOwnerIsNotAReplacement() {
    UUID teacher = UUID.randomUUID();
    UUID model = model(teacher);
    repository.put(teacher, course, PersonalKeyUse.GENERATOR, model);

    repository.put(teacher, course, PersonalKeyUse.GENERATOR, model);

    assertThat(rows(course)).hasSize(1);
    assertThat(events(course)).containsExactly("ACTIVATED");
  }

  @Test
  void removingAKeyDeactivatesItsActivationsWithoutDeletingRows() {
    UUID teacher = UUID.randomUUID();
    UUID key = key(teacher);
    UUID model = deployment(key);
    UUID otherKeyModel = model(teacher);
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model);
    repository.put(teacher, course, PersonalKeyUse.GENERATOR, model);
    repository.put(teacher, course, PersonalKeyUse.AGENT, otherKeyModel);

    assertThat(repository.deleteByCredential(key)).isEqualTo(2);

    assertThat(rows(course)).hasSize(3);
    assertThat(enabledRows(course)).isEqualTo(1);
    assertThat(jdbc.queryForList("select deactivation_reason from " + TABLE + " where not enabled"
        + " and course_cohort_id = ?", String.class, course)).containsOnly("KEY_REMOVED");
    assertThat(events(course)).filteredOn("AUTO_DEACTIVATED"::equals).hasSize(2);
  }

  @Test
  void removingAModelDeactivatesOnlyItsActivations() {
    UUID teacher = UUID.randomUUID();
    UUID removed = model(teacher);
    UUID kept = model(teacher);
    repository.put(teacher, course, PersonalKeyUse.TUTOR, removed);
    repository.put(teacher, course, PersonalKeyUse.GENERATOR, kept);

    assertThat(repository.deleteByDeployment(removed)).isEqualTo(1);
    assertThat(repository.deleteByDeployment(removed)).isZero();

    assertThat(rows(course)).hasSize(2);
    assertThat(repository.findAll(course)).extracting(found -> found.use()).containsExactly(PersonalKeyUse.GENERATOR);
    assertThat(jdbc.queryForObject("select deactivation_reason from " + TABLE + " where not enabled"
        + " and course_cohort_id = ?", String.class, course)).isEqualTo("MODEL_REMOVED");
    assertThat(events(course)).containsExactly("ACTIVATED", "ACTIVATED", "AUTO_DEACTIVATED");
  }

  @Test
  void aSharedUseIsDeactivatedByAnyActorAndKeepsTheOwnerOfTheRow() {
    UUID teacher = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));

    assertThat(repository.delete(course, PersonalKeyUse.TUTOR, admin)).isTrue();

    var row = jdbc.queryForMap("select owner_user_id, deactivated_by from " + TABLE + " where course_cohort_id = ?",
        course);
    assertThat(row).containsEntry("owner_user_id", teacher).containsEntry("deactivated_by", admin);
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

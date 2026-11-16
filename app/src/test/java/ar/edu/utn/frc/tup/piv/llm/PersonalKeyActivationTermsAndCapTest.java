package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PersonalKeyActivationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Settings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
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

/** Fase 3 sobre la base real: términos y tope por alumno guardados en la activación, baja con actor y motivo
 * (GESTOR o ADMIN) y gasto del alumno acotado al período. */
class PersonalKeyActivationTermsAndCapTest {
  private static final UUID ORG = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final String TABLE = "llm.personal_key_course_activation";
  private static final String EVENTS = "llm.personal_key_activation_events";
  private static final Instant ACCEPTED = Instant.parse("2026-11-10T12:00:00Z");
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
  void theTermsAndTheStudentCapAreSavedWithTheActivationAndReadBack() {
    UUID teacher = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher),
        new Settings(new BigDecimal("2.5"), "WEEK", "v2", ACCEPTED));

    var settings = repository.find(course, PersonalKeyUse.TUTOR, null).orElseThrow().settings();

    assertThat(settings.studentCapUsd()).isEqualByComparingTo("2.5");
    assertThat(settings.studentCapPeriod()).isEqualTo("WEEK");
    assertThat(settings.termsVersion()).isEqualTo("v2");
    assertThat(settings.termsAcceptedAt()).isEqualTo(ACCEPTED);
    assertThat(settings.hasStudentCap()).isTrue();
  }

  @Test
  void activatingWithoutTheLegacyOverloadLeavesNoTermsAndNoCap() {
    UUID teacher = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));

    assertThat(repository.find(course, PersonalKeyUse.TUTOR, null).orElseThrow().settings())
        .isEqualTo(Settings.NONE);
  }

  @Test
  void activatingAgainTheSameModelRefreshesTheTermsAndTheCapWithoutAnotherRow() {
    UUID teacher = UUID.randomUUID();
    UUID model = model(teacher);
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model, new Settings(BigDecimal.ONE, "MONTH", "v1", ACCEPTED));
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model, new Settings(null, null, "v2", ACCEPTED.plusSeconds(60)));

    assertThat(rows(course)).hasSize(1);
    var settings = repository.find(course, PersonalKeyUse.TUTOR, null).orElseThrow().settings();
    assertThat(settings.termsVersion()).isEqualTo("v2");
    assertThat(settings.hasStudentCap()).isFalse();
  }

  @Test
  void replacingTheKeyOfAnotherTeacherKeepsTheOldRowDeactivatedWithItsEvent() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    repository.put(first, course, PersonalKeyUse.TUTOR, model(first), new Settings(null, null, "v1", ACCEPTED));
    repository.put(second, course, PersonalKeyUse.TUTOR, model(second), new Settings(null, null, "v2", ACCEPTED));

    assertThat(rows(course)).hasSize(2);
    assertThat(jdbc.queryForMap("select enabled, deactivation_reason, deactivated_by, terms_version from " + TABLE
        + " where course_cohort_id = ? and owner_user_id = ?", course, first))
        .containsEntry("enabled", false).containsEntry("deactivation_reason", "REPLACED_BY_NEW_ACTIVATION")
        .containsEntry("deactivated_by", second).containsEntry("terms_version", "v1");
    assertThat(events(course)).containsExactlyInAnyOrder("ACTIVATED", "REPLACED", "ACTIVATED");
    assertThat(repository.find(course, PersonalKeyUse.TUTOR, null).orElseThrow().owner()).isEqualTo(second);
  }

  @Test
  void theOwnerChangesAndRemovesTheStudentCapAndEachChangeLeavesItsEvent() {
    UUID teacher = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher), new Settings(null, null, "v2", ACCEPTED));

    assertThat(repository.updateStudentCap(course, PersonalKeyUse.TUTOR, teacher, new BigDecimal("4"), "COURSE")).isTrue();
    var settings = repository.find(course, PersonalKeyUse.TUTOR, null).orElseThrow().settings();
    assertThat(settings.studentCapUsd()).isEqualByComparingTo("4");
    assertThat(settings.studentCapPeriod()).isEqualTo("COURSE");

    assertThat(repository.updateStudentCap(course, PersonalKeyUse.TUTOR, other, BigDecimal.ONE, "WEEK"))
        .as("solo el dueño").isFalse();
    assertThat(repository.updateStudentCap(course, PersonalKeyUse.TUTOR, teacher, null, null)).isTrue();
    assertThat(repository.find(course, PersonalKeyUse.TUTOR, null).orElseThrow().settings().hasStudentCap()).isFalse();
    assertThat(events(course)).containsExactly("ACTIVATED", "CAP_CHANGED", "CAP_CHANGED");
  }

  @Test
  void deactivateAsKeepsTheRowWithTheActorAndTheReasonAndWritesTheEvent() {
    UUID teacher = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    repository.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher), new Settings(null, null, "v2", ACCEPTED));

    var done = repository.deactivateAs(course, PersonalKeyUse.TUTOR, null, admin, "Uso indebido").orElseThrow();

    assertThat(done.owner()).isEqualTo(teacher);
    assertThat(done.deactivatedBy()).isEqualTo(admin);
    assertThat(done.reason()).isEqualTo("Uso indebido");
    assertThat(done.deactivatedAt()).isNotNull();
    assertThat(jdbc.queryForMap("select enabled, deactivated_by, deactivation_reason from " + TABLE
        + " where course_cohort_id = ?", course))
        .containsEntry("enabled", false).containsEntry("deactivated_by", admin)
        .containsEntry("deactivation_reason", "Uso indebido");
    assertThat(jdbc.queryForMap("select event_type, owner_user_id, actor_user_id, reason from " + EVENTS
        + " where course_cohort_id = ? and event_type = 'DEACTIVATED'", course))
        .containsEntry("owner_user_id", teacher).containsEntry("actor_user_id", admin)
        .containsEntry("reason", "Uso indebido");
    assertThat(repository.deactivateAs(course, PersonalKeyUse.TUTOR, null, admin, "otra vez")).isEmpty();
  }

  @Test
  void theGeneratorIsDeactivatedOnlyForTheNamedOwner() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    repository.put(first, course, PersonalKeyUse.GENERATOR, model(first), Settings.NONE);
    repository.put(second, course, PersonalKeyUse.GENERATOR, model(second), Settings.NONE);

    assertThat(repository.deactivateAs(course, PersonalKeyUse.GENERATOR, first, admin, "x")).isPresent();

    assertThat(repository.find(course, PersonalKeyUse.GENERATOR, first)).isEmpty();
    assertThat(repository.find(course, PersonalKeyUse.GENERATOR, second)).isPresent();
  }

  @Test
  void theStudentSpendCanBeLimitedToAPeriod() {
    UUID student = UUID.randomUUID();
    spend(student, "2026-10-20T10:00:00Z", "1.00", "tutor", "USER");
    spend(student, "2026-11-03T10:00:00Z", "0.50", "agent", "USER");
    spend(student, "2026-11-10T10:00:00Z", "0.25", "evaluator", "USER");
    spend(student, "2026-11-10T11:00:00Z", "9.00", "tutor", "GLOBAL");
    spend(student, "2026-11-10T11:00:00Z", "9.00", "generator", "USER");
    spend(UUID.randomUUID(), "2026-11-10T11:00:00Z", "9.00", "tutor", "USER");

    assertThat(repository.personalKeySpend(course, student)).isEqualByComparingTo("1.75");
    assertThat(repository.personalKeySpend(course, student, null)).isEqualByComparingTo("1.75");
    assertThat(repository.personalKeySpend(course, student, Instant.parse("2026-11-01T00:00:00Z")))
        .isEqualByComparingTo("0.75");
    assertThat(repository.personalKeySpend(course, student, Instant.parse("2026-11-09T00:00:00Z")))
        .isEqualByComparingTo("0.25");
    assertThat(repository.personalKeySpend(course, student, Instant.parse("2026-12-01T00:00:00Z"))).isZero();
  }

  private void spend(UUID student, String at, String cost, String domain, String scope) {
    jdbc.update("insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain, course_cohort_id,"
        + " user_id, input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts, credential_scope)"
        + " values (?, 'TUTOR', 'fake', 'm', ?, ?, ?, 1, 1, ?, 1, 'OK', 1, ?::llm.provider_credential_scope)",
        Timestamp.from(Instant.parse(at)), domain, course, student, new BigDecimal(cost), scope);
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

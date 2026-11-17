package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort.AutoDeactivation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

/** Los diez avisos in-app (adenda §6) contra Postgres real: cada uno entra al outbox hacia
 * {@code notifications.events} con {@code recipient_user_id}, su tipo y las variables de la adenda; el
 * {@code event_id} es determinístico y un mismo hecho no se repite. Ninguno usa el tópico viejo. */
class TeacherNoticeOutboxAdapterTest {
  private static final String TOPIC = "notifications.events";
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private MutableClock clock;
  private TeacherNoticeOutboxAdapter notices;
  private PersonalKeyActivationRepository activations;
  private UUID org;
  private UUID course;
  private UUID teacher;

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
  void arrange() {
    clock = new MutableClock(Instant.parse("2026-11-10T15:00:00Z"));
    notices = new TeacherNoticeOutboxAdapter(jdbc, new ObjectMapper(), new TeacherNoticeRecipients(jdbc), clock,
        TOPIC);
    activations = new PersonalKeyActivationRepository(jdbc);
    org = UUID.randomUUID();
    course = UUID.randomUUID();
    teacher = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, org);
    // Contenedor descartable del test: cada caso parte sin avisos de los anteriores.
    jdbc.update("delete from llm.event_outbox where event_type like 'AI_%'");
  }

  @Test
  void keySuspendedAndWithoutBalanceGoToTheOwnerOfEveryActivationUsingTheKey() {
    UUID key = key(teacher);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, deployment(key));
    UUID suspension = UUID.randomUUID();

    assertThat(notices.keySuspended(key, suspension, Instant.parse("2026-11-10T16:30:00Z"))).isEqualTo(1);
    assertThat(notices.keyWithoutBalance(key, UUID.randomUUID())).isEqualTo(1);

    var suspended = only("AI_TEACHER_KEY_SUSPENDED");
    assertThat(suspended).containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("function_name", "tutor").containsEntry("suspended_until_label", "10/11 a las 13:30");
    assertThat(only("AI_TEACHER_KEY_NO_BALANCE")).containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("function_name", "tutor").doesNotContainKey("suspended_until_label");
    assertLeftOnlyInAppTopic();
  }

  @Test
  void aSuspensionWithoutEndDateOmitsTheLabelSoTheTemplateUsesItsDefault() {
    UUID key = key(teacher);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, deployment(key));

    notices.keySuspended(key, UUID.randomUUID(), null);

    assertThat(only("AI_TEACHER_KEY_SUSPENDED")).doesNotContainKey("suspended_until_label");
  }

  @Test
  void replacedAndAutoDeactivatedGoToTheOwnerWithoutNamingWhoReplaced() {
    Instant at = Instant.parse("2026-11-10T14:00:00Z");

    assertThat(notices.keyReplaced(course, ModelFunction.TUTOR, teacher, at)).isEqualTo(1);
    assertThat(notices.keyAutoDeactivated(course, ModelFunction.EVALUATOR, teacher,
        AutoDeactivation.LEFT_COURSE, at)).isEqualTo(1);
    assertThat(notices.keyAutoDeactivated(course, ModelFunction.EVALUATOR, teacher,
        AutoDeactivation.ROLE_CHANGED, at.plusSeconds(1))).isEqualTo(1);
    assertThat(notices.keyAutoDeactivated(course, ModelFunction.EVALUATOR, teacher,
        AutoDeactivation.MODEL_REMOVED, at.plusSeconds(2))).isEqualTo(1);

    assertThat(only("AI_TEACHER_KEY_REPLACED")).containsOnlyKeys("recipient_user_id", "function_name")
        .containsEntry("recipient_user_id", teacher.toString()).containsEntry("function_name", "tutor");
    assertThat(payloads("AI_TEACHER_KEY_AUTO_DEACTIVATED")).extracting(p -> p.get("reason_label"))
        .containsExactlyInAnyOrder("dejaste el curso", "cambió tu rol en el curso", "se quitó el modelo de la key");
  }

  @Test
  void fallbackUsedGoesToTheActivationOwnerOncePerCourseFunctionAndDay() {
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    var key = new FallbackSpendPort.Key(org, course, ModelFunction.TUTOR, "2026-11");

    assertThat(notices.fallbackUsed(key)).isEqualTo(1);
    assertThat(notices.fallbackUsed(key)).as("mismo día: no se repite").isZero();
    assertThat(count("AI_FALLBACK_USED")).isEqualTo(1);
    assertThat(only("AI_FALLBACK_USED")).containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("function_name", "tutor").containsEntry("date_label", "10/11/2026");

    clock.set(Instant.parse("2026-11-11T15:00:00Z"));
    assertThat(notices.fallbackUsed(key)).as("otro día: avisa de nuevo").isEqualTo(1);
    assertThat(count("AI_FALLBACK_USED")).isEqualTo(2);
    UUID otherCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", otherCourse, org);
    activations.put(teacher, otherCourse, PersonalKeyUse.TUTOR, model(teacher));
    assertThat(notices.fallbackUsed(new FallbackSpendPort.Key(org, otherCourse, ModelFunction.TUTOR, "2026-11")))
        .as("otro curso: aviso propio").isEqualTo(1);
  }

  @Test
  void fallbackCapReachedCarriesTheAmountAndThePeriodAndRepeatsOnlyOncePerPeriod() {
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    var month = new FallbackSpendPort.Key(org, course, ModelFunction.TUTOR, "2026-11");

    assertThat(notices.fallbackCapReached(month, new BigDecimal("12.5"))).isEqualTo(1);
    assertThat(notices.fallbackCapReached(month, new BigDecimal("12.5"))).isZero();
    assertThat(notices.fallbackCapReached(new FallbackSpendPort.Key(org, course, ModelFunction.TUTOR, "2026-W46"),
        BigDecimal.TEN)).isEqualTo(1);
    assertThat(notices.fallbackCapReached(new FallbackSpendPort.Key(org, course, ModelFunction.TUTOR, "COURSE"),
        BigDecimal.ONE)).isEqualTo(1);

    assertThat(payloads("AI_FALLBACK_CAP_REACHED")).extracting(p -> p.get("cap_amount_usd") + "/"
        + p.get("cap_period_label")).containsExactlyInAnyOrder("12.50/este mes", "10.00/esta semana",
            "1.00/este curso");
  }

  @Test
  void modeChangesReachOwnersOfEveryActivationIncludingDeactivatedAndTheAdminOnlyOnce() {
    UUID other = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    UUID secondCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", secondCourse, org);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    activations.put(other, secondCourse, PersonalKeyUse.TUTOR, model(other));
    activations.delete(secondCourse, PersonalKeyUse.TUTOR, other);

    assertThat(notices.modeChangeScheduled(org, ModelFunction.TUTOR, FunctionMode.OFF,
        Instant.parse("2026-11-17T15:00:00Z"), admin)).isEqualTo(3);
    assertThat(notices.modeChangeScheduled(org, ModelFunction.TUTOR, FunctionMode.OFF,
        Instant.parse("2026-11-17T15:00:00Z"), admin)).as("mismo cambio: no se repite").isZero();
    assertThat(notices.modeChanged(org, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, teacher, 3))
        .as("el ADMIN que también es dueño recibe uno solo").isEqualTo(2);

    assertThat(payloads("AI_FUNCTION_MODE_CHANGE_SCHEDULED")).extracting(p -> p.get("recipient_user_id"))
        .containsExactlyInAnyOrder(teacher.toString(), other.toString(), admin.toString());
    assertThat(payloads("AI_FUNCTION_MODE_CHANGE_SCHEDULED")).allSatisfy(p -> assertThat(p)
        .containsEntry("function_name", "tutor").containsEntry("new_mode_label", "apagada")
        .containsEntry("effective_date_label", "17/11/2026"));
    assertThat(payloads("AI_FUNCTION_MODE_CHANGED")).allSatisfy(p -> assertThat(p)
        .containsEntry("new_mode_label", "solo con key del docente").doesNotContainKey("effective_date_label"));
  }

  @Test
  void codeAgentCoursePolicyNotifiesTheTeacherWhoActivatedIt() {
    activations.put(teacher, course, PersonalKeyUse.CODE_AGENT, model(teacher));
    var change = new ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort.CourseModeChange(
        org, course, ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, 1, null);
    assertThat(notices.courseModeChanged(change)).isEqualTo(1);
    assertThat(only("AI_FUNCTION_MODE_CHANGED"))
        .containsEntry("recipient_user_id", teacher.toString());
  }

  @Test
  void returnedToOrganizationReachesOnlyOwnersOfEnabledKeys() {
    UUID gone = UUID.randomUUID();
    UUID secondCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", secondCourse, org);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    activations.put(gone, secondCourse, PersonalKeyUse.TUTOR, model(gone));
    activations.delete(secondCourse, PersonalKeyUse.TUTOR, gone);

    assertThat(notices.returnedToOrganization(org, ModelFunction.TUTOR, 4)).isEqualTo(1);

    assertThat(only("AI_FUNCTION_RETURNED_TO_ORGANIZATION")).containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("function_name", "tutor");
  }

  @Test
  void gradingMovedToManualGoesToTheEnabledOwnerOrElseTheLastDeactivatedOne() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    activations.put(first, course, PersonalKeyUse.EVALUATOR, model(first));
    activations.delete(course, PersonalKeyUse.EVALUATOR, first);
    activations.put(second, course, PersonalKeyUse.EVALUATOR, model(second));
    activations.delete(course, PersonalKeyUse.EVALUATOR, second);

    assertThat(notices.gradingMovedToManual(null, course, ModelFunction.EVALUATOR, 4, "lote-1")).isEqualTo(1);
    assertThat(notices.gradingMovedToManual(null, course, ModelFunction.EVALUATOR, 4, "lote-1")).isZero();

    assertThat(only("AI_GRADING_MOVED_TO_MANUAL")).containsEntry("recipient_user_id", second.toString())
        .containsEntry("pending_count", 4).doesNotContainKey("function_name");
    assertThat(jdbc.queryForObject("select organization_id from llm.event_outbox where event_type = ?", UUID.class,
        "AI_GRADING_MOVED_TO_MANUAL")).as("organización deducida del curso").isEqualTo(org);
  }

  @Test
  void withoutAnActivationThereIsNobodyToNotify() {
    assertThat(notices.fallbackUsed(new FallbackSpendPort.Key(org, course, ModelFunction.TUTOR, "2026-11"))).isZero();
    assertThat(notices.gradingMovedToManual(org, course, ModelFunction.TUTOR, 1, "x")).isZero();
    assertThat(notices.returnedToOrganization(org, ModelFunction.TUTOR, 4)).isZero();
    assertThat(count(null)).isZero();
  }

  @Test
  void theEventIdIsAHashOfTypeRecipientAndFactNotARandomValue() {
    UUID recipient = UUID.randomUUID();

    assertThat(TeacherNoticeOutboxAdapter.eventId("AI_FALLBACK_USED", recipient, "a|b"))
        .isEqualTo(TeacherNoticeOutboxAdapter.eventId("AI_FALLBACK_USED", recipient, "a|b"))
        .isNotEqualTo(TeacherNoticeOutboxAdapter.eventId("AI_FALLBACK_USED", recipient, "a|c"))
        .isNotEqualTo(TeacherNoticeOutboxAdapter.eventId("AI_TEACHER_KEY_REPLACED", recipient, "a|b"))
        .isNotEqualTo(TeacherNoticeOutboxAdapter.eventId("AI_FALLBACK_USED", UUID.randomUUID(), "a|b"));
  }

  @Test
  void aPayloadWithACourseNameCarriesItAndTheOneWithoutDoesNotSerializeTheField() throws Exception {
    var mapper = new ObjectMapper().setPropertyNamingStrategy(
        com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE);
    var withoutName = TeacherNoticePayload.to("u").function("tutor");
    var withName = new TeacherNoticePayload("u", "Programación I", "tutor", null, null, null, null, null, null, null,
        null);

    assertThat(mapper.readTree(mapper.writeValueAsString(withoutName)).has("course_name")).isFalse();
    assertThat(mapper.readTree(mapper.writeValueAsString(withName)).get("course_name").asText())
        .isEqualTo("Programación I");
  }

  // Los puntos de disparo reales de la key personal: el reemplazo y la baja por quitar key o modelo.
  @Test
  void replacingAnotherTeachersActivationNotifiesThePreviousOwnerAndReplacingYourOwnDoesNot() {
    activations.setNotices(notices);
    UUID second = UUID.randomUUID();
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));

    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    assertThat(count("AI_TEACHER_KEY_REPLACED")).as("se reemplazó a sí mismo").isZero();

    activations.put(second, course, PersonalKeyUse.TUTOR, model(second));

    assertThat(only("AI_TEACHER_KEY_REPLACED")).containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("function_name", "tutor");
    assertThat(jdbc.queryForObject("select organization_id from llm.event_outbox where event_type = ?", UUID.class,
        "AI_TEACHER_KEY_REPLACED")).isEqualTo(org);
  }

  @Test
  void removingTheKeyOrTheModelNotifiesTheOwnerOfEveryActivationItClosed() {
    activations.setNotices(notices);
    UUID key = key(teacher);
    UUID deployment = deployment(key);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, deployment);
    UUID secondCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", secondCourse, org);
    UUID removedModel = model(teacher);
    activations.put(teacher, secondCourse, PersonalKeyUse.EVALUATOR, removedModel);

    assertThat(activations.deleteByCredential(key)).isEqualTo(1);
    assertThat(activations.deleteByDeployment(removedModel)).isEqualTo(1);

    assertThat(payloads("AI_TEACHER_KEY_AUTO_DEACTIVATED")).extracting(p -> p.get("function_name"))
        .containsExactlyInAnyOrder("tutor", "evaluador");
    assertThat(payloads("AI_TEACHER_KEY_AUTO_DEACTIVATED")).allSatisfy(p -> assertThat(p)
        .containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("reason_label", "se quitó el modelo de la key"));
  }

  // L11: el listener de membresía y el reconciliador cierran por el mismo repositorio.
  @Test
  void aMembershipLossNotifiesTheOwnerWithTheReasonOfTheCause() {
    var membership = new PersonalKeyMembershipRepository(jdbc);
    membership.setNotices(notices);
    UUID readOnly = UUID.randomUUID();
    UUID secondCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", secondCourse, org);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    activations.put(readOnly, secondCourse, PersonalKeyUse.TUTOR, model(readOnly));

    assertThat(membership.deactivateByMembership(teacher, course, "PROFESSOR_UNASSIGNED")).isEqualTo(1);
    assertThat(membership.deactivateByMembership(teacher, course, "PROFESSOR_UNASSIGNED")).as("idempotente").isZero();
    assertThat(membership.deactivateByMembership(readOnly, secondCourse, "PROFESSOR_READ_ONLY")).isEqualTo(1);

    assertThat(payloads("AI_TEACHER_KEY_AUTO_DEACTIVATED")).extracting(p -> p.get("recipient_user_id") + "/"
        + p.get("reason_label")).containsExactlyInAnyOrder(teacher + "/dejaste el curso",
            readOnly + "/cambió tu rol en el curso");
  }

  @Test
  void theNightlyReconcilerPathNotifiesToo() {
    var membership = new PersonalKeyMembershipRepository(jdbc);
    membership.setNotices(notices);
    activations.put(teacher, course, PersonalKeyUse.TUTOR, model(teacher));
    UUID id = membership.listEnabled().stream().filter(e -> e.owner().equals(teacher)).findFirst().orElseThrow().id();

    assertThat(membership.deactivateEnabled(id, "MEMBERSHIP_LOST")).isTrue();

    assertThat(only("AI_TEACHER_KEY_AUTO_DEACTIVATED")).containsEntry("recipient_user_id", teacher.toString())
        .containsEntry("function_name", "tutor").containsEntry("reason_label", "dejaste el curso");
  }

  private void assertLeftOnlyInAppTopic() {
    assertThat(jdbc.queryForList("select distinct topic from llm.event_outbox where event_type like 'AI_%'",
        String.class)).containsExactly(TOPIC);
  }

  private static Map<String, Object> only(String type) {
    assertThat(payloads(type)).hasSize(1);
    return payloads(type).get(0);
  }

  // Los avisos del curso o la organización de este test: filtra por tipo y destinatarios propios.
  private static List<Map<String, Object>> payloads(String type) {
    return jdbc.queryForList("select payload::text from llm.event_outbox where event_type = ? and topic = ?"
        + " order by created_at, event_id", String.class, type, TOPIC).stream().map(TeacherNoticeOutboxAdapterTest::parse)
        .toList();
  }

  private static Map<String, Object> parse(String json) {
    try {
      @SuppressWarnings("unchecked")
      Map<String, Object> parsed = new ObjectMapper().readValue(json, Map.class);
      return parsed;
    } catch (Exception failure) {
      throw new IllegalStateException(failure);
    }
  }

  private static int count(String type) {
    return type == null
        ? jdbc.queryForObject("select count(*) from llm.event_outbox where event_type like 'AI_%'", Integer.class)
        : jdbc.queryForObject("select count(*) from llm.event_outbox where event_type = ?", Integer.class, type);
  }

  private UUID key(UUID owner) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?, ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, owner, owner, org);
  }

  private UUID model(UUID owner) {
    return deployment(key(owner));
  }

  private static UUID deployment(UUID key) {
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities) values (?, ?, 'fake', '1', ?, '1', '{}'::jsonb)",
        deployment, key, "m" + deployment);
    return deployment;
  }

  private static final class MutableClock extends Clock {
    private Instant now;

    MutableClock(Instant start) {
      this.now = start;
    }

    void set(Instant value) {
      this.now = value;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}

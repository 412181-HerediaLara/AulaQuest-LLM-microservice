package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * V178: durable authoring requests and ChangeSets, idempotent per
 * (cohort, teacher, key) and with a single ChangeSet per request. It also
 * checks that function/domain constraints already accept {@code authoring}.
 */
@DisplayName("V178 - durable authoring and ChangeSets")
class V178MigrationIT extends AbstractIntegrationIT {

  private final UUID cohort = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();
  private final List<UUID> requestIds = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (UUID id : requestIds) {
      jdbc.update("delete from llm.authoring_requests where id = ?", id);
    }
  }

  @Test
  void migrationV178IsAppliedSuccessfully() {
    Integer applied =
        jdbc.queryForObject(
            "select count(*) from llm.flyway_schema_history where version = '178' and success",
            Integer.class);
    assertThat(applied).isEqualTo(1);
  }

  @Test
  void requestsAndChangesetsTablesExist() {
    Integer tables =
        jdbc.queryForObject(
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('authoring_requests', 'authoring_changesets')",
            Integer.class);
    assertThat(tables).isEqualTo(2);
  }

  @Test
  void theSameIdempotencyKeyCannotCreateTwoRequestsForTheSameTeacherAndCohort() {
    insertRequest(UUID.randomUUID(), cohort, "same-key");

    assertThatThrownBy(() -> insertRequest(UUID.randomUUID(), cohort, "same-key"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void theSameKeyInAnotherCohortIsAccepted() {
    insertRequest(UUID.randomUUID(), cohort, "shared-key");
    UUID otherCohort = UUID.randomUUID();

    UUID otherRequest = insertRequest(UUID.randomUUID(), otherCohort, "shared-key");

    assertThat(otherRequest).isNotNull();
    jdbc.update("delete from llm.authoring_requests where course_cohort_id = ?", otherCohort);
  }

  @Test
  void aRequestCannotHaveTwoChangesets() {
    UUID requestId = insertRequest(UUID.randomUUID(), cohort, "one-changeset");
    insertChangeSet(requestId);

    assertThatThrownBy(() -> insertChangeSet(requestId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void theStatusCheckRejectsAnUnknownState() {
    UUID requestId = insertRequest(UUID.randomUUID(), cohort, "bad-status");

    assertThatThrownBy(
            () -> jdbc.update("update llm.authoring_requests set status = 'NOPE' where id = ?", requestId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void functionAndDomainConstraintsAcceptAuthoringAndPreservePracticalGrader() {
    assertThat(constraintDefinition("function_model_config_function_check"))
        .contains("authoring", "practical_grader");
    assertThat(constraintDefinition("course_function_model_config_function_check"))
        .contains("authoring", "practical_grader");
    assertThat(constraintDefinition("ai_call_log_domain_check"))
        .contains("authoring", "practical_grader");
  }

  @Test
  void aCourseCanOverrideTheAuthoringFunction() {
    UUID requestCohort = UUID.randomUUID();
    jdbc.update(
        "insert into llm.course_function_model_config (course_cohort_id, function,"
            + " model_deployment_id) values (?, 'authoring', ?)",
        requestCohort,
        fakeDeployment("tutor"));

    String function =
        jdbc.queryForObject(
            "select function from llm.course_function_model_config where course_cohort_id = ?",
            String.class,
            requestCohort);
    assertThat(function).isEqualTo("authoring");

    jdbc.update(
        "delete from llm.course_function_model_config where course_cohort_id = ?", requestCohort);
  }

  private UUID insertRequest(UUID id, UUID courseCohortId, String idempotencyKey) {
    jdbc.update(
        "insert into llm.authoring_requests (id, course_cohort_id, challenge_id, requested_by,"
            + " idempotency_key, payload_sha256, base_revision, snapshot_sha256, instruction,"
            + " snapshot) values (?, ?, ?, ?, ?, ?, ?, ?, ?, '[]'::jsonb)",
        id,
        courseCohortId,
        challenge,
        teacher,
        idempotencyKey,
        "a".repeat(64),
        "base-sha",
        "b".repeat(64),
        "Agregá validaciones");
    requestIds.add(id);
    return id;
  }

  private void insertChangeSet(UUID requestId) {
    jdbc.update(
        "insert into llm.authoring_changesets (request_id, schema_version, content,"
            + " content_sha256) values (?, 1, '{}'::jsonb, ?)",
        requestId,
        "c".repeat(64));
  }

  private String constraintDefinition(String name) {
    return jdbc.queryForObject(
        "select pg_get_constraintdef(c.oid) from pg_constraint c"
            + " join pg_class t on t.oid = c.conrelid"
            + " join pg_namespace n on n.oid = t.relnamespace"
            + " where n.nspname = 'llm' and c.conname = ?",
        String.class,
        name);
  }
}

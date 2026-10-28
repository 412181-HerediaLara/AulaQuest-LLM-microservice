package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** The organization columns of an empty schema have no default: a row written without
 * organization context is rejected instead of landing in a tenant. */
class OrganizationScopeMigrationIT extends AbstractIntegrationIT {

  @Test
  void noOrganizationColumnHasADefault() {
    List<String> withDefault = jdbc.queryForList(
        "select table_name || '.' || column_name from information_schema.columns"
            + " where table_schema = 'llm' and column_name = 'organization_id'"
            + " and column_default is not null",
        String.class);

    assertThat(withDefault).isEmpty();
  }

  @Test
  void aConversationWithoutOrganizationIsRejected() {
    assertThatThrownBy(() -> jdbc.update(
            "insert into llm.conversations (course_cohort_id, learner_id, titulo)"
                + " values (?, ?, 'chat')",
            UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void aCourseKeyedRowOfAnUnregisteredCourseIsRejected() {
    assertThatThrownBy(() -> jdbc.update(
            "insert into llm.course_agent_settings (course_cohort_id) values (?)",
            UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("no owning organization");
  }

  @Test
  void aCourseKeyedRowTakesTheOrganizationOfItsRegisteredCourse() {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        course, TestOrganization.ID);

    jdbc.update("insert into llm.course_agent_settings (course_cohort_id) values (?)", course);

    assertThat(jdbc.queryForObject(
            "select organization_id from llm.course_agent_settings where course_cohort_id = ?",
            UUID.class, course))
        .isEqualTo(TestOrganization.ID);
  }

  @Test
  void aCourseEventWithoutOrganizationIsRejectedButAPlatformEventIsNot() {
    assertThatThrownBy(() -> insertOutbox("CALIBRATION_ACTIVATED"))
        .isInstanceOf(DataAccessException.class);

    insertOutbox("PARAMETER_CATALOG_DECLARED");

    assertThat(jdbc.queryForObject(
            "select count(*) from llm.event_outbox where event_type = 'PARAMETER_CATALOG_DECLARED'"
                + " and organization_id is null",
            Integer.class))
        .isPositive();
  }

  private void insertOutbox(String eventType) {
    jdbc.update(
        "insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
            + " occurred_at, payload) values (?, 't', 'k', ?, 'tema-07-llm-service', now(), '{}')",
        UUID.randomUUID(), eventType);
  }
}

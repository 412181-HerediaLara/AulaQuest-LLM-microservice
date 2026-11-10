package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The organization columns of an empty schema have no default and no fallback: a row written
 * without organization context stays unscoped (NULL) instead of landing in a tenant. */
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
  void aConversationOfAnUnregisteredCourseIsRejected() {
    assertRejectedWithoutRegisteringTheCourse(null,
        "insert into llm.conversations (id, course_cohort_id, learner_id, titulo) values (?, ?, ?, 'chat')",
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  }

  @Test
  void aCourseKeyedRowOfAnUnregisteredCourseIsRejected() {
    assertRejectedWithoutRegisteringTheCourse("course_agent_settings",
        "insert into llm.course_agent_settings (course_cohort_id) values (?)", UUID.randomUUID());
  }

  /** The IT base registers courses on first write; this test needs the real behavior. */
  private void assertRejectedWithoutRegisteringTheCourse(String table, String sql, Object... args) {
    if (table != null) {
      jdbc.execute("alter table llm." + table + " disable trigger a_it_register_course");
    }
    try {
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(sql, args))
          .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    } finally {
      if (table != null) {
        jdbc.execute("alter table llm." + table + " enable trigger a_it_register_course");
      }
    }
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
  void aCourseEventWithoutARegisteredOwnerKeepsNoTenant() {
    UUID event = insertOutbox("CALIBRATION_ACTIVATED");

    assertThat(jdbc.queryForObject(
            "select organization_id from llm.event_outbox where event_id = ?",
            UUID.class, event))
        .isNull();

    UUID platform = insertOutbox("PARAMETER_CATALOG_DECLARED");
    assertThat(jdbc.queryForObject(
            "select organization_id from llm.event_outbox where event_id = ?",
            UUID.class, platform))
        .isNull();
  }

  private UUID insertOutbox(String eventType) {
    UUID event = UUID.randomUUID();
    jdbc.update(
        "insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
            + " occurred_at, payload) values (?, 't', 'k', ?, 'tema-07-llm-service', now(), '{}')",
        event, eventType);
    return event;
  }
}

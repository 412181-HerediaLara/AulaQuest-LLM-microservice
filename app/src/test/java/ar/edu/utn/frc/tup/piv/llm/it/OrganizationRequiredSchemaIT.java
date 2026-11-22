package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** Punto 8 del PR 3: una fila nueva siempre trae organización; el catálogo puede no tenerla. */
class OrganizationRequiredSchemaIT extends AbstractIntegrationIT {

  @Test
  void aNewRowWithoutOrganizationIsRejected() {
    UUID course = UUID.randomUUID();
    // The IT base registers courses on first write; this test needs the real behavior.
    jdbc.execute("alter table llm.course_agent_settings disable trigger a_it_register_course");
    try {
      assertThatThrownBy(() -> jdbc.update("insert into llm.course_agent_settings (course_cohort_id) values (?)",
          course)).isInstanceOf(DataAccessException.class);
    } finally {
      jdbc.execute("alter table llm.course_agent_settings enable trigger a_it_register_course");
    }
  }

  /** Un incidente de moderación sin curso es válido: el trigger no puede rechazarlo (el pedido no se corta). */
  @Test
  void aModerationIncidentWithoutACourseKeepsNoOrganizationAndIsStored() {
    UUID id = UUID.randomUUID();
    try {
      jdbc.update("insert into llm.moderation_incidents (id, user_id, course_id, status) values (?, 'u', null,"
          + " 'CONFIRMED')", id);

      assertThat(jdbc.queryForObject("select organization_id from llm.moderation_incidents where id = ?",
          UUID.class, id)).isNull();
    } finally {
      jdbc.update("delete from llm.moderation_incidents where id = ?", id);
    }
  }

  @Test
  void everyOrganizationColumnIsRequiredExceptTheCatalog() {
    var unprotected = jdbc.queryForList(
        "select c.table_name from information_schema.columns c join information_schema.tables t"
            + " on t.table_schema=c.table_schema and t.table_name=c.table_name and t.table_type='BASE TABLE'"
            + " where c.table_schema='llm' and c.column_name='organization_id' and c.is_nullable='YES'"
            + " and c.table_name not in ('rubric_families','evaluator_skill_artifacts','evaluator_skill_catalog_courses',"
            + "'evaluator_skill_catalog_tags','evaluator_skill_attachments','provider_credentials','ai_call_log',"
            + "'audit_events','event_outbox','model_deployments','calibration_runs','calibration_policies',"
            + "'moderation_incidents','moderation_decisions','moderation_remoderation_queue','evaluator_skill_clone_audits',"
            + "'evaluator_skill_usage_history','evaluator_availability_snapshots','evaluation_profile_snapshots',"
            + "'calibration_verification_windows','evaluation_presets','help_manuals')"
            + " and not exists (select 1 from pg_trigger g where g.tgrelid=('llm.'||c.table_name)::regclass"
            + " and g.tgname='zz_require_organization_id' and not g.tgisinternal)",
        String.class);
    assertThat(unprotected).isEmpty();
  }

  /** Un CHECK NOT VALID habría rechazado este UPDATE: la fila vieja no se podría purgar ni actualizar. */
  @Test
  void aLegacyRowWithoutOrganizationStillUpdatesButCannotBeGivenANullOrganization() {
    UUID course = UUID.randomUUID();
    jdbc.execute("alter table llm.course_agent_settings disable trigger a_it_register_course");
    jdbc.execute("alter table llm.course_agent_settings disable trigger zz_require_organization_id");
    try {
      jdbc.update("insert into llm.course_agent_settings (course_cohort_id) values (?)", course);
    } finally {
      jdbc.execute("alter table llm.course_agent_settings enable trigger zz_require_organization_id");
      jdbc.execute("alter table llm.course_agent_settings enable trigger a_it_register_course");
    }
    try {
      assertThat(jdbc.update("update llm.course_agent_settings set course_cohort_id = course_cohort_id"
          + " where course_cohort_id = ?", course)).isEqualTo(1);
      assertThat(jdbc.update("update llm.course_agent_settings set organization_id = organization_id"
          + " where course_cohort_id = ?", course)).isEqualTo(1);
      jdbc.update("update llm.course_agent_settings set organization_id = ? where course_cohort_id = ?",
          UUID.randomUUID(), course);
      assertThatThrownBy(() -> jdbc.update("update llm.course_agent_settings set organization_id = null"
          + " where course_cohort_id = ?", course)).isInstanceOf(DataAccessException.class);
    } finally {
      jdbc.update("delete from llm.course_agent_settings where course_cohort_id = ?", course);
    }
  }
}

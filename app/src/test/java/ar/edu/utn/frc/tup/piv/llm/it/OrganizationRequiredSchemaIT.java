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

  @Test
  void everyOrganizationColumnIsRequiredExceptTheCatalog() {
    var unprotected = jdbc.queryForList(
        "select c.table_name from information_schema.columns c join information_schema.tables t"
            + " on t.table_schema=c.table_schema and t.table_name=c.table_name and t.table_type='BASE TABLE'"
            + " where c.table_schema='llm' and c.column_name='organization_id' and c.is_nullable='YES'"
            + " and c.table_name not in ('rubric_families','evaluator_skills','evaluator_skill_catalog_courses',"
            + "'evaluator_skill_catalog_tags','evaluator_skill_attachments','provider_credentials','ai_call_log',"
            + "'audit_events','event_outbox','model_deployments','calibration_runs','calibration_policies',"
            + "'moderation_decisions','moderation_remoderation_queue','evaluator_skill_clone_audits',"
            + "'evaluator_skill_usage_history','evaluator_availability_snapshots','evaluation_profile_snapshots',"
            + "'calibration_verification_windows','evaluation_presets','help_manuals')"
            + " and not exists (select 1 from pg_constraint k where k.conrelid=('llm.'||c.table_name)::regclass"
            + " and k.contype='c' and pg_get_constraintdef(k.oid) like '%organization_id IS NOT NULL%')",
        String.class);
    assertThat(unprotected).isEmpty();
  }
}

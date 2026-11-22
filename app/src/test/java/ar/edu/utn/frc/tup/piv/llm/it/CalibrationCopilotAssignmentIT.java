package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

/** CALIBRATION_COPILOT (V269): la migración amplía los CHECK de asignación global, por curso y de
 * dominio del log de llamadas, sin filas ni datos. */
@Transactional
class CalibrationCopilotAssignmentIT extends AbstractIntegrationIT {

  @Test
  void theCheckConstraintsAcceptCalibrationCopilotGloballyAndPerCourse() {
    UUID model = fakeDeployment("tutor");
    // La base de los IT es compartida: otro IT del copiloto puede haber dejado la fila (org, function). Se borra
    // dentro de la transacción de este test, así que el rollback la restaura.
    jdbc.update("delete from llm.function_model_config where organization_id = ? and function = 'calibration_copilot'",
        TestOrganization.ID);

    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) values (?, 'calibration_copilot', ?, true, now())", TestOrganization.ID, model);
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function,"
        + " model_deployment_id) values (?, 'calibration_copilot', ?)", UUID.randomUUID(), model);
  }

  @Test
  void theAiCallLogDomainAcceptsCalibrationCopilot() {
    jdbc.update("insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
        + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
        + " attempts) values (now(), ?, 'CALIBRATION_COPILOT', 'fake', 'm1', 'calibration_copilot', ?, true,"
        + " 10, 10, 0, 1, 'OK', 1)", TestOrganization.ID, UUID.randomUUID());
  }

  @Test
  void aFunctionOutsideTheClosedListIsStillRejected() {
    UUID model = fakeDeployment("tutor");

    assertThatThrownBy(() -> jdbc.update("insert into llm.function_model_config (organization_id, function,"
        + " model_deployment_id, enabled, updated_at) values (?, 'copiloto_inventado', ?, true, now())",
        TestOrganization.ID, model))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}

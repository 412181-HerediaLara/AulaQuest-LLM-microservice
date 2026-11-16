package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Las horas de retención se leen tal como se guardaron, con o sin tope de respaldo. */
class FunctionPolicyRepositoryHoldHoursIT extends AbstractIntegrationIT {
  @Autowired private FunctionPolicyPort policies;

  @Test
  void aStoredHoldIsReadBackEvenWithoutACapPeriodAndANullOneReadsTheDefault() {
    UUID org = UUID.randomUUID();
    try (var ignored = organizationScope.bindOrganization(org)) {
      var base = FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR);
      var saved = policies.save(new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.ORGANIZATION,
          true, null, null, 48, null, 0, null, null));

      assertThat(saved.aiHoldHours()).as("48 sin período de tope").isEqualTo(48);
      assertThat(policies.find(org, ModelFunction.TUTOR).orElseThrow().aiHoldHours()).isEqualTo(48);

      jdbc.update("update llm.function_availability_policy set ai_hold_hours=null where organization_id=?", org);
      assertThat(policies.find(org, ModelFunction.TUTOR).orElseThrow().aiHoldHours())
          .as("columna nula").isEqualTo(base.aiHoldHours());
    }
  }
}

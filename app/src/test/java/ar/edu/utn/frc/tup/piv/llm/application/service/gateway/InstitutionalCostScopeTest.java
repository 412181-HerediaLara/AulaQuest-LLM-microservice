package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostSession;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class InstitutionalCostScopeTest {
  @Test
  void explicitInstitutionalDomainsNeverInheritTheStudentCapabilityAndAlwaysRestoreIt() {
    var session = mock(ProviderCostSession.class);
    ProviderCostScope.with(session, () -> {
      for (var domain : new AiCallDomain[] {AiCallDomain.PLATFORM, AiCallDomain.MODERATION, AiCallDomain.EVALUATOR,
          AiCallDomain.GENERATOR, AiCallDomain.OPEN_ANSWER_GRADER}) {
        assertThrows(IllegalStateException.class, () -> AiCallScope.with(new AiCallAttribution(domain, null, null), () -> {
          assertNull(ProviderCostScope.current());
          assertEquals(domain, AiCallScope.current().domain());
          throw new IllegalStateException("synthetic");
        }));
        assertEquals(session, ProviderCostScope.current());
      }
      return null;
    });
    assertNull(ProviderCostScope.current());
    assertEquals(AiCallAttribution.NONE, AiCallScope.current());
  }

  @Test
  void studentStagesAndExplicitWorkersKeepTheCapabilityWithoutLeakingIt() {
    var session = mock(ProviderCostSession.class);
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, UUID.randomUUID(), UUID.randomUUID());
    var task = ProviderCostScope.with(session, () -> AiCallScope.with(attribution,
        () -> AiCallScope.propagate(() -> {
          assertEquals(attribution, AiCallScope.current());
          assertEquals(session, ProviderCostScope.current());
          return "done";
        })));
    assertNull(ProviderCostScope.current());
    assertEquals("done", task.get());
    assertNull(ProviderCostScope.current());
    assertEquals(AiCallAttribution.NONE, AiCallScope.current());
  }
}

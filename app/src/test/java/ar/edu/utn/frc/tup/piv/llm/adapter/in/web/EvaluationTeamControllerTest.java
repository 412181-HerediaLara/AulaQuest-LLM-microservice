package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort.Member;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationTeamReadService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationTeamReadService.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationTeamReadService.TeamView;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class EvaluationTeamControllerTest {
  @AfterEach
  void clearAuthentication() {
    SecurityContextHolder.clearContext();
  }

  private static void authenticateAdmin() {
    var auth = new UsernamePasswordAuthenticationToken("backoffice-service", "n/a",
        Set.of(new SimpleGrantedAuthority("llm.model-assignment.manage")));
    auth.setDetails(new GatewayCallerDetails(UUID.randomUUID().toString(), "request", "trace", Set.of(),
        Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  private static EvaluationTeamController controller(EvaluationTeamReadService service) {
    return new EvaluationTeamController(service, "backoffice-service", "llm.model-assignment.manage", "");
  }

  @Test
  void aCallerWithoutIdentityNeverReachesTheService() {
    var service = mock(EvaluationTeamReadService.class);

    assertThatThrownBy(() -> controller(service).get()).isInstanceOf(RuntimeException.class);
    verifyNoInteractions(service);
  }

  @Test
  void mapsEachFunctionWithItsCredentialModelLimitsAndTheFamilyWarning() {
    var service = mock(EvaluationTeamReadService.class);
    UUID deployment = UUID.randomUUID();
    UUID credential = UUID.randomUUID();
    var assigned = new Member(ModelFunction.EVALUATOR_B, deployment, credential, "copilot luna", "openai-compatible",
        "gpt-6-luna", "128000", "MANUAL");
    var noLimits = new Member(ModelFunction.EVALUATOR, UUID.randomUUID(), UUID.randomUUID(), "copilot", "openai",
        "gpt-6", null, null);
    when(service.read()).thenReturn(new TeamView(List.of(new Slot(ModelFunction.EVALUATOR, noLimits),
        new Slot(ModelFunction.EVALUATOR_B, assigned), new Slot(ModelFunction.EVALUATOR_ARBITER, null)),
        AssignmentWarning.sameFamily()));
    authenticateAdmin();

    var response = controller(service).get();

    assertThat(response.warning().code()).isEqualTo(AssignmentWarning.SAME_FAMILY);
    var principal = response.members().get(0);
    assertThat(principal.function()).isEqualTo("evaluator");
    assertThat(principal.limitsCertified()).isFalse();
    assertThat(principal.limitsSource()).isNull();
    var second = response.members().get(1);
    assertThat(second.function()).isEqualTo("evaluator_b");
    assertThat(second.modelDeploymentId()).isEqualTo(deployment);
    assertThat(second.credentialId()).isEqualTo(credential);
    assertThat(second.credentialName()).isEqualTo("copilot luna");
    assertThat(second.limitsCertified()).isTrue();
    assertThat(second.limitsSource()).isEqualTo("MANUAL");
    var arbiter = response.members().get(2);
    assertThat(arbiter.modelDeploymentId()).isNull();
    assertThat(arbiter.limitsCertified()).isFalse();
  }
}

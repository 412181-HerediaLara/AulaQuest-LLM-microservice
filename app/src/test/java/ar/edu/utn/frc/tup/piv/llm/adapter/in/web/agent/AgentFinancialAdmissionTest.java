package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AgentFinancialAdmissionTest {
  private final AgentMentionService service = mock(AgentMentionService.class);
  private final AgentGatewayAuthorization authorization = mock(AgentGatewayAuthorization.class);

  private static AgentMentionService.Request request(String student) {
    return new AgentMentionService.Request(
        "message", UUID.randomUUID().toString(), "thread", "student", student, "question");
  }

  @Test
  void aMissingGatewayAuthorizationIsUnauthenticated() {
    var request = request(UUID.randomUUID().toString());
    when(service.requiresBudgetIdentity(request)).thenReturn(true);
    var admission = new AgentFinancialAdmission(service, null);

    assertThatThrownBy(() -> admission.actor(request))
        .satisfies(e -> assertCoded(e, "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED))
        .hasMessage("Falta identidad confiable");
  }

  @Test
  void aNonUuidStudentIsAFieldValidationError() {
    var request = request("not-a-uuid");
    when(service.requiresBudgetIdentity(request)).thenReturn(true);
    var admission = new AgentFinancialAdmission(service, authorization);

    assertThatThrownBy(() -> admission.actor(request))
        .satisfies(e -> {
          CodedException coded = assertCoded(e, "VALIDATION_ERROR", HttpStatus.BAD_REQUEST);
          assertThat(coded.getMessage()).isEqualTo("student_id debe ser UUID");
          assertThat(coded.errors()).containsExactly(
              Map.of("field", "student_id", "code", "VALIDATION_INVALID_FORMAT", "params", Map.of()));
        });
  }

  @Test
  void aTrustedStudentIsResolvedByTheGatewayAuthorization() {
    var student = UUID.randomUUID();
    var request = request(student.toString());
    var identity = new CallerIdentity("chat-service", student, "request", "trace");
    when(service.requiresBudgetIdentity(request)).thenReturn(true);
    when(authorization.requireBudgetActor(student)).thenReturn(identity);

    assertThat(new AgentFinancialAdmission(service, authorization).actor(request)).isSameAs(identity);
  }
}

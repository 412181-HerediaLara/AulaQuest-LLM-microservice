package ar.edu.utn.frc.tup.piv.llm.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.MentionAdmission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** #6684 — dropped_role y course_disabled se cuentan pero no se registran en la tabla. */
class AgentMentionDiscardTest {

  private final AgentMentionService service = mock(AgentMentionService.class);
  private final AgentEnablementService enablement = mock(AgentEnablementService.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final AgentMentionController controller =
      new AgentMentionController(
          service,
          new MentionSenderValidator(),
          new MentionLoopCircuitBreaker(),
          new AgentSelfMentionSanitizer(),
          new MentionAdmission(null, enablement, new AgentMentionMetrics(meters)));

  private static AgentMentionRequest request(UUID cohort, String role) {
    return new AgentMentionRequest(
        "msg-" + UUID.randomUUID(), cohort, "th-" + UUID.randomUUID(), role, "al-1", "@agente hola");
  }

  private double counter(String outcome, UUID cohort) {
    var counter =
        meters.find("llm.agent.mentions")
            .tags("outcome", outcome, "course_cohort_id", cohort.toString())
            .counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName("Un remitente con rol inválido: 204, contador y sin fila")
  void droppedRoleIsCountedButNotLogged() {
    UUID cohort = UUID.randomUUID();

    var response = controller.handleMention(request(cohort, "bot"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(counter("dropped_role", cohort)).isEqualTo(1.0);
    verify(service, never()).logDiscarded(any(), any(), any());
    verify(service, never()).processMention(any(), any());
  }

  @Test
  @DisplayName("Un curso sin el agente habilitado: 204, contador y sin fila")
  void courseDisabledIsCountedButNotLogged() {
    UUID cohort = UUID.randomUUID();
    when(enablement.mentionsEnabled(cohort)).thenReturn(false);

    var response = controller.handleMention(request(cohort, "student"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(counter("course_disabled", cohort)).isEqualTo(1.0);
    verify(service, never()).logDiscarded(any(), any(), any());
    verify(service, never()).processMention(any(), any());
  }
}

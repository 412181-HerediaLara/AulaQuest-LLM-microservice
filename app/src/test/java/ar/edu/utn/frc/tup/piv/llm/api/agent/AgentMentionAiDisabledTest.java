package ar.edu.utn.frc.tup.piv.llm.api.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.MentionAdmission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

/**
 * Pruebas unitarias de corte al @agente para cursos sin IA (AC-6, FR-011).
 */
class AgentMentionAiDisabledTest {

  private final AgentMentionService service = mock(AgentMentionService.class);
  private final CourseAiModePort modePort = mock(CourseAiModePort.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private AgentMentionController controller;

  @BeforeEach
  void setUp() {
    var guard = new CourseAiGuard(modePort);
    var metrics = new AgentMentionMetrics(meters);
    controller =
        new AgentMentionController(
            service,
            new MentionSenderValidator(),
            new MentionLoopCircuitBreaker(),
            new AgentSelfMentionSanitizer(),
            new MentionAdmission(null, null, metrics),
            guard);
  }

  private static AgentMentionRequest request(UUID cohort, String role) {
    return new AgentMentionRequest(
        "msg-" + UUID.randomUUID(), cohort, "th-" + UUID.randomUUID(), role, "al-1", "@agente ¿cómo resuelvo esto?");
  }

  private double counter(String outcome, UUID cohort) {
    var counter =
        meters.find("llm.agent.mentions")
            .tags("outcome", outcome, "course_cohort_id", cohort.toString())
            .counter();
    return counter == null ? 0 : counter.count();
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  @DisplayName("Curso sin IA descarta la mención con 204 y métrica AI_DISABLED sin llamar a RAG ni modelo")
  void courseWithoutAiReturnsNoContentAndRecordsMetric(CourseAiMode mode) {
    UUID cohort = UUID.randomUUID();
    when(modePort.modeOf(cohort)).thenReturn(mode);

    var response = controller.handleMention(request(cohort, "student"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(counter("ai_disabled", cohort)).isEqualTo(1.0);
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("Curso con IA habilitada procesa la mención normalmente vía RAG y modelo")
  void courseWithAiEnabledProcessesMentionNormally() {
    UUID cohort = UUID.randomUUID();
    when(modePort.modeOf(cohort)).thenReturn(CourseAiMode.AI_ENABLED);
    when(service.processMention(any(), any()))
        .thenReturn(Optional.of(new AgentMentionService.Response("Respuesta con citas", List.of(), "OK")));

    var response = controller.handleMention(request(cohort, "student"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    verify(service).processMention(any(), any());
  }
}

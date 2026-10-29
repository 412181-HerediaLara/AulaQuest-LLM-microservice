package ar.edu.utn.frc.tup.piv.llm.moderation;

import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmDecision;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmDecisionExpiredPayload;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmDecisionResolvedPayload;
import ar.edu.utn.frc.tup.piv.llm.compat.chat.LlmModerationResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Actual consumer DTO sources from notifications b448ab3; only package names relocated. */
class ModerationConsumerCompatibilityTest {
  private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

  @Test
  void actualPublisherProducesPayloadReadableByPreviousListener() throws Exception {
    var producer = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer.class);
    var decisions = org.mockito.Mockito.mock(
        ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort.class);
    var publisher = new ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging.ModerationEventPublisher(
        org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class), producer, decisions);
    UUID message = UUID.randomUUID();
    UUID decision = UUID.randomUUID();
    org.mockito.Mockito.when(decisions.findCourseIdByKey(message.toString()))
        .thenReturn(java.util.Optional.of("course-id"));
    publisher.publishDecisionResolved(
        new ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent(
            message.toString(), "BLOCK", "HIGH", "THREAT", decision, null).withDiagnostic("QUOTA_EXHAUSTED"));
    var payload = org.mockito.ArgumentCaptor.forClass(java.util.Map.class);
    org.mockito.Mockito.verify(producer).enqueueForCourse(org.mockito.ArgumentMatchers.eq("llm.events"),
        org.mockito.ArgumentMatchers.eq(message.toString()),
        org.mockito.ArgumentMatchers.eq("MODERATION_DECISION_RESOLVED"), payload.capture(),
        org.mockito.ArgumentMatchers.eq("course-id"));
    LlmDecisionResolvedPayload old = mapper.readValue(mapper.writeValueAsString(payload.getValue()),
        LlmDecisionResolvedPayload.class);
    assertThat(old.messageId()).isEqualTo(message);
    assertThat(old.decisionId()).isEqualTo(decision);
    assertThat(old.decision()).isEqualTo(LlmDecision.BLOCK);
  }

  @Test
  void previousHttpDtoConsumesAllExistingVerdictsAndOptionalDiagnosis() throws Exception {
    for (ModerationSeverity severity : ModerationSeverity.values()) {
      ModerationDecision decision = ModerationDecision.verdict(UUID.randomUUID().toString(),
          "omni-moderation", 10L, "hash", new ModerationDecision.Outcome(severity, ModerationCategory.THREAT));
      var response = ModerationApiMapper.toResponse(decision.withDegradationReason("QUOTA_EXHAUSTED"));
      String json = mapper.writeValueAsString(response);
      LlmModerationResponse previous = mapper.readValue(json, LlmModerationResponse.class);
      assertThat(previous.decision().name()).isEqualTo(response.decision().name());
      assertThat(previous.decisionId()).isEqualTo(response.decisionId());
      assertThat(previous.severity().name()).isEqualTo(response.severity());
      assertThat(previous.classifierUsed()).isEqualTo(response.classifierUsed());
      assertThat(previous.latencyMs()).isEqualTo(10L);
      assertThat(mapper.readTree(json).path("diagnostic_code").asText()).isEqualTo("QUOTA_EXHAUSTED");
    }
  }

  @Test
  void previousHttpDtoRetainsPendingAndNullFields() throws Exception {
    ModerationDecision pending = ModerationDecision.pending("message", "ENGINE_UNAVAILABLE", "none", 20L, "hash");
    var response = ModerationApiMapper.toResponse(pending);
    String json = mapper.writeValueAsString(response);
    LlmModerationResponse previous = mapper.readValue(json, LlmModerationResponse.class);
    assertThat(previous.decision()).isEqualTo(LlmDecision.PENDING);
    assertThat(previous.severity()).isNull();
    assertThat(previous.category()).isNull();
    assertThat(previous.classifierUsed()).isNull();
    assertThat(mapper.readTree(json).has("diagnostic_code")).isFalse();
  }

  @Test
  void previousListenersConsumeExtendedAndHistoricalPayloads() throws Exception {
    UUID message = UUID.randomUUID();
    UUID decision = UUID.randomUUID();
    String resolved = """
        {"message_id":"%s","decision":"ALLOW","severity":"LOW","category":null,
         "decision_id":"%s","resolved_at":"2026-10-24T12:00:00Z","diagnostic_code":"NO_AI"}
        """.formatted(message, decision);
    assertThat(mapper.readValue(resolved, LlmDecisionResolvedPayload.class).decision()).isEqualTo(LlmDecision.ALLOW);
    String expired = """
        {"message_id":"%s","decision_id":"%s","expired_at":"2026-10-24T12:00:00Z",
         "diagnostic_code":"RETRIES_EXHAUSTED"}
        """.formatted(message, decision);
    assertThat(mapper.readValue(expired, LlmDecisionExpiredPayload.class).decisionId()).isEqualTo(decision);
    var historical = mapper.readTree(resolved);
    ((com.fasterxml.jackson.databind.node.ObjectNode) historical).remove("diagnostic_code");
    assertThat(mapper.treeToValue(historical, LlmDecisionResolvedPayload.class).messageId()).isEqualTo(message);
  }
}

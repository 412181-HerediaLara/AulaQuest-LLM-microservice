package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledCacheEvictionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseAiToggledListenerTest {
  private final CourseAiEnabledCacheEvictionPort cache = mock(CourseAiEnabledCacheEvictionPort.class);
  private final DeadLetterPublisher dead = mock(DeadLetterPublisher.class);
  private final CourseAiToggledListener listener = new CourseAiToggledListener(cache, dead, new ObjectMapper());
  private final UUID cohort = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final Map<String, Object> headers = Map.of(
      IdentityHeaders.TRACEPARENT, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
      IdentityHeaders.REQUEST_ID, "req-1");

  private String event(String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"COURSE_COHORT_AI_TOGGLED\","
        + "\"event_version\":1,\"timestamp\":\"2026-10-31T12:00:00Z\","
        + "\"producer\":\"tema-02-courses-service\",\"organization_id\":\"" + organization
        + "\",\"payload\":" + payload + "}";
  }

  @Test
  void validAndRepeatedEventsEvictEachTime() {
    String body = event("{\"course_cohort_id\":\"" + cohort + "\"}");
    listener.onMessage(body, null, headers);
    listener.onMessage(body, null, headers);
    verify(cache, times(2)).evict(cohort);
    verifyNoInteractions(dead);
  }

  @Test
  void malformedAndOtherEventsAreIgnored() {
    listener.onMessage("{", null, headers);
    listener.onMessage("{\"event_type\":\"OTHER\"}", null, headers);
    verifyNoInteractions(cache, dead);
  }

  @Test
  void invalidEventsAreDeadLettered() {
    String valid = event("{\"course_cohort_id\":\"" + cohort + "\"}");
    listener.onMessage(valid.replace("\"event_version\":1", "\"event_version\":2"), "key", headers);
    listener.onMessage(valid, "key", Map.of());
    Map<String, Object> contradictory = new HashMap<>(headers);
    contradictory.put("organization_id", UUID.randomUUID().toString());
    listener.onMessage(valid, "key", contradictory);
    listener.onMessage(event("{}"), "key", headers);
    listener.onMessage(event("{\"course_cohort_id\":\"bad\"}"), "key", headers);
    verify(dead, times(5)).send(eq(KafkaTopics.COURSES_EVENTS), eq("key"), any(), any());
    verifyNoInteractions(cache);
  }
}

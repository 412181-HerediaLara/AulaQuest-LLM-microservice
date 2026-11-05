package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.domain.verification.VerificationResult;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class VerificationResultOutboxAdapterTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID INCIDENT = UUID.randomUUID();
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private static VerificationResult result() {
    return new VerificationResult(COURSE, DEPLOYMENT, "QUOTA_EXCEEDED", INCIDENT);
  }

  private static JdbcTemplate stubbedJdbc(int... results) {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    org.mockito.stubbing.OngoingStubbing<Integer> stubbing =
        when(jdbc.update(anyString(), any(Object[].class)));
    for (int result : results) {
      stubbing = stubbing.thenReturn(result);
    }
    return jdbc;
  }

  @Test
  void theVerificationResultGoesToLlmEventsByDefault() throws Exception {
    // LLM-004: evaluation-events no existe en la plataforma (KAFKA_EVENT_STANDARD
    // lo migra a llm.events) y nadie lo consume ahí.
    org.springframework.beans.factory.annotation.Value value =
        VerificationResultOutboxAdapter.class
            .getConstructor(JdbcTemplate.class, String.class)
            .getParameters()[1]
            .getAnnotation(org.springframework.beans.factory.annotation.Value.class);

    assertThat(value.value()).isEqualTo("${llm.verifications.topic:llm.events}");
  }

  @Test
  void firstPublishIsPersistedAndReturnsTrue() {
    VerificationResultOutboxAdapter adapter =
        new VerificationResultOutboxAdapter(stubbedJdbc(1), "evaluation-events");

    assertThat(adapter.publish(result(), new Correlation("req-1", TRACEPARENT))).isTrue();
  }

  @Test
  void duplicatePublishReturnsFalseWithoutAPartialWrite() {
    VerificationResultOutboxAdapter adapter =
        new VerificationResultOutboxAdapter(stubbedJdbc(1, 0), "evaluation-events");
    VerificationResult result = result();
    Correlation correlation = new Correlation("req-1", TRACEPARENT);

    assertThat(adapter.publish(result, correlation)).isTrue();
    assertThat(adapter.publish(result, correlation)).isFalse();
  }

  @Test
  void storesDeterministicEventIdMessageKeyAndCorrelation() {
    JdbcTemplate jdbc = stubbedJdbc(1);
    VerificationResultOutboxAdapter adapter =
        new VerificationResultOutboxAdapter(jdbc, "evaluation-events");
    VerificationResult result = result();

    adapter.publish(result, new Correlation("req-42", TRACEPARENT));

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> argument = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), argument.capture());

    assertThat(sql.getValue())
        .contains("on conflict (event_id) do nothing")
        .contains("'VERIFICATION_RESULT'")
        .contains("'verification_result_id'", "'course_cohort_id'", "'deployment_id'",
            "'reason_code'", "'incident_id'")
        .doesNotContain("verificationResultId", "courseCohortId", "deploymentId",
            "reasonCode", "incidentId")
        .doesNotContainIgnoringCase("prompt", "transcript", "score", "secret");

    Object[] values = argument.getValue();
    assertThat(values).hasSize(11);
    assertThat(values[0]).isEqualTo(result.verificationResultId());
    assertThat(values[1]).isEqualTo("evaluation-events");
    assertThat(values[2]).isEqualTo(COURSE.toString());
    assertThat(values[3]).isEqualTo(result.verificationResultId().toString());
    assertThat(values[4]).isEqualTo(COURSE.toString());
    assertThat(values[5]).isEqualTo(DEPLOYMENT.toString());
    assertThat(values[6]).isEqualTo("QUOTA_EXCEEDED");
    assertThat(values[7]).isEqualTo(INCIDENT.toString());
    assertThat(values[8]).isEqualTo("req-42");
    assertThat(values[9]).isEqualTo(TRACEPARENT);
    // The row carries the organization that owns the verified course.
    assertThat(sql.getValue()).contains("organization_id", "llm.course_organizations");
    assertThat(values[10]).isEqualTo(COURSE);
  }

  @Test
  void publishesAnIncidentlessResultWithANullIncident() {
    JdbcTemplate jdbc = stubbedJdbc(1);
    VerificationResultOutboxAdapter adapter =
        new VerificationResultOutboxAdapter(jdbc, "evaluation-events");

    adapter.publish(new VerificationResult(COURSE, DEPLOYMENT, "BACKEND_ERROR", null),
        new Correlation("req-7", TRACEPARENT));

    ArgumentCaptor<Object[]> argument = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(anyString(), argument.capture());
    assertThat(argument.getValue()[7]).isNull();
  }
}

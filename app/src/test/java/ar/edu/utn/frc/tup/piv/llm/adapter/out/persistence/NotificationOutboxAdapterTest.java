package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class NotificationOutboxAdapterTest {

  private static final UUID SOURCE = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RECIPIENT = UUID.randomUUID();
  private static final UUID SUBJECT = UUID.randomUUID();
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private static NotificationRequest request() {
    return new NotificationRequest(
        SOURCE, Kind.EVALUATOR_UNAVAILABLE, COURSE, RECIPIENT, Role.ADMIN, SUBJECT);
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
  void firstRequestIsPersistedAndReturnsTrue() {
    NotificationOutboxAdapter adapter =
        new NotificationOutboxAdapter(stubbedJdbc(1), "notification-events");

    assertThat(adapter.request(request(), new Correlation("req-1", TRACEPARENT))).isTrue();
  }

  @Test
  void duplicateRequestReturnsFalseWithoutAPartialWrite() {
    NotificationOutboxAdapter adapter =
        new NotificationOutboxAdapter(stubbedJdbc(1, 0), "notification-events");
    NotificationRequest request = request();
    Correlation correlation = new Correlation("req-1", TRACEPARENT);

    assertThat(adapter.request(request, correlation)).isTrue();
    assertThat(adapter.request(request, correlation)).isFalse();
  }

  @Test
  void storesDeterministicEventIdMessageKeyAndCorrelation() {
    JdbcTemplate jdbc = stubbedJdbc(1);
    NotificationOutboxAdapter adapter = new NotificationOutboxAdapter(jdbc, "notification-events");
    NotificationRequest request = request();

    adapter.request(request, new Correlation("req-42", TRACEPARENT));

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> argument = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), argument.capture());

    assertThat(sql.getValue())
        .contains("on conflict (event_id) do nothing")
        .contains("'NOTIFICATION_REQUESTED'")
        .doesNotContainIgnoringCase("prompt", "transcript", "score", "secret");

    Object[] values = argument.getValue();
    assertThat(values).hasSize(13);
    assertThat(values[0]).isEqualTo(request.notificationRequestId());
    assertThat(values[1]).isEqualTo("notification-events");
    assertThat(values[2]).isEqualTo(COURSE.toString());
    assertThat(values[3]).isEqualTo(request.notificationRequestId().toString());
    assertThat(values[4]).isEqualTo(SOURCE.toString());
    assertThat(values[5]).isEqualTo("EVALUATOR_UNAVAILABLE");
    assertThat(values[6]).isEqualTo(COURSE.toString());
    assertThat(values[7]).isEqualTo(RECIPIENT.toString());
    assertThat(values[8]).isEqualTo("ADMIN");
    assertThat(values[9]).isEqualTo(SUBJECT.toString());
    assertThat(values[10]).isEqualTo("req-42");
    assertThat(values[11]).isEqualTo(TRACEPARENT);
    // The row carries the organization that owns the course of the notification.
    assertThat(sql.getValue()).contains("organization_id", "llm.course_organizations");
    assertThat(values[12]).isEqualTo(COURSE);
  }
}

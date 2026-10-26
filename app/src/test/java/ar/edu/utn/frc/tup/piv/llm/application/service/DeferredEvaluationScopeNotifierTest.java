package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IncidentAffectedCoursesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** D-111/D-112: una cohorte que se suma a un incidente ya abierto recibe su
 * propio aviso durable, sin duplicar a una cohorte ya notificada. */
class DeferredEvaluationScopeNotifierTest {

  private static final String TRACEPARENT_PATTERN =
      "00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}";

  private final UUID incidentId = UUID.randomUUID();
  private final UUID openCohortId = UUID.randomUUID();
  private final UUID newCohortId = UUID.randomUUID();
  private final UUID adminId = UUID.randomUUID();
  private final UUID teacherId = UUID.randomUUID();

  private final IncidentAffectedCoursesPort affectedCourses =
      mock(IncidentAffectedCoursesPort.class);
  private final RecipientDirectoryPort recipients = mock(RecipientDirectoryPort.class);
  private final NotificationPort notifications = mock(NotificationPort.class);

  @Test
  void notifiesAdminsAndTeachersWhenTheCohortIsNewToTheIncident() {
    when(affectedCourses.findAffectedCourses(incidentId)).thenReturn(List.of(openCohortId));
    when(recipients.resolve(eq(newCohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(newCohortId), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of(teacherId));
    when(notifications.request(any(), any())).thenReturn(true);

    int persisted = notifier(true).notifyCohortJoinedOpenIncident(incidentId, newCohortId);

    assertThat(persisted).isEqualTo(2);
    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues()).extracting(NotificationRequest::recipientId)
        .containsExactlyInAnyOrder(adminId, teacherId);
    assertThat(request.getAllValues()).allSatisfy(stored -> {
      assertThat(stored.kind()).isEqualTo(Kind.EVALUATOR_UNAVAILABLE);
      assertThat(stored.sourceEventId()).isEqualTo(incidentId);
      assertThat(stored.subjectId()).isEqualTo(incidentId);
      assertThat(stored.courseCohortId()).isEqualTo(newCohortId);
    });
  }

  @Test
  void sendsAValidCorrelationBecauseThePathHasNoKafkaHeaders() {
    when(affectedCourses.findAffectedCourses(incidentId)).thenReturn(List.of());
    when(recipients.resolve(eq(newCohortId), any(), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(notifications.request(any(), any())).thenReturn(true);

    notifier(true).notifyCohortJoinedOpenIncident(incidentId, newCohortId);

    var correlation = ArgumentCaptor.forClass(Correlation.class);
    verify(notifications, times(2)).request(any(), correlation.capture());
    assertThat(correlation.getAllValues()).allSatisfy(captured -> {
      assertThat(captured.requestId()).isNotBlank();
      assertThat(captured.traceparent()).matches(TRACEPARENT_PATTERN);
    });
  }

  @Test
  void doesNotRepeatTheAlertForACohortAlreadyAffectedByTheIncident() {
    when(affectedCourses.findAffectedCourses(incidentId))
        .thenReturn(List.of(openCohortId, newCohortId));

    int persisted = notifier(true).notifyCohortJoinedOpenIncident(incidentId, newCohortId);

    assertThat(persisted).isZero();
    verifyNoInteractions(recipients);
    verifyNoInteractions(notifications);
  }

  @Test
  void doesNothingWhenNotificationsAreDisabled() {
    int persisted = notifier(false).notifyCohortJoinedOpenIncident(incidentId, newCohortId);

    assertThat(persisted).isZero();
    verifyNoInteractions(affectedCourses);
    verifyNoInteractions(recipients);
    verifyNoInteractions(notifications);
  }

  @Test
  void doesNothingWhenTheIncidentOrCohortIsMissing() {
    int withoutIncident = notifier(true).notifyCohortJoinedOpenIncident(null, newCohortId);
    int withoutCohort = notifier(true).notifyCohortJoinedOpenIncident(incidentId, null);

    assertThat(withoutIncident).isZero();
    assertThat(withoutCohort).isZero();
    verifyNoInteractions(affectedCourses);
    verifyNoInteractions(recipients);
    verifyNoInteractions(notifications);
  }

  @Test
  void collapsesRepeatedRecipientsReturnedByTheDirectory() {
    when(affectedCourses.findAffectedCourses(incidentId)).thenReturn(List.of());
    when(recipients.resolve(eq(newCohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId, adminId));
    when(recipients.resolve(eq(newCohortId), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    int persisted = notifier(true).notifyCohortJoinedOpenIncident(incidentId, newCohortId);

    assertThat(persisted).isEqualTo(1);
    verify(notifications, times(1)).request(any(), any());
  }

  @Test
  void persistsNothingWhenTheDirectoryResolvesNoRecipients() {
    when(affectedCourses.findAffectedCourses(incidentId)).thenReturn(List.of());
    when(recipients.resolve(eq(newCohortId), any(), isNull(), any())).thenReturn(null);

    int persisted = notifier(true).notifyCohortJoinedOpenIncident(incidentId, newCohortId);

    assertThat(persisted).isZero();
    verify(notifications, never()).request(any(), any());
  }

  private DeferredEvaluationScopeNotifier notifier(boolean enabled) {
    return new DeferredEvaluationScopeNotifier(
        affectedCourses, recipients, notifications, enabled, new CorrelationFactory());
  }
}

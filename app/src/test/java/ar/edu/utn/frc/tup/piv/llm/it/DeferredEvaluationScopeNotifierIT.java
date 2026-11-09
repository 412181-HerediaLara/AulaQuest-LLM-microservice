package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IncidentAffectedCoursesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.DeadLetterPublisher;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.IncidentNotificationListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * IT de extremo a extremo de D-111/D-112: cuando una cohorte nueva se suma a un
 * incidente de evaluador ya abierto, {@link AttemptEvaluationService#evaluate}
 * encola {@code NOTIFICATION_REQUESTED} para ADMIN y TEACHER de esa cohorte en el
 * outbox transaccional, sin repetir el aviso de la cohorte que abrió el incidente.
 *
 * <p>Los unit tests existentes ({@code DeferredEvaluationScopeNotifierTest},
 * {@code AttemptEvaluationServiceScopeNotifierTest}) mockean el repositorio, el
 * directorio y el outbox, así que no pueden ver el SQL real del {@code on conflict
 * (event_id) do nothing} ni la atomicidad de la transacción. Esta clase ejercita el
 * camino de producción completo —{@code evaluate} → directorio de destinatarios →
 * {@code NotificationOutboxAdapter} → {@code llm.event_outbox}— contra un PostgreSQL
 * real de Testcontainers con todas las migraciones Flyway aplicadas.
 *
 * <p>El transporte Kafka no forma parte de este camino: el consumidor de
 * {@code ATTEMPT_CLOSED} deja que la evaluación gestione claims y transacciones
 * cortas antes y después del proveedor. El IT dispara el servicio y el worker
 * directamente, sin depender del retry asíncrono de Spring Kafka.
 */
@TestPropertySource(
    properties = {
      "llm.credentials.master-key=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
      "llm.scheduling.enabled=false",
      "spring.task.scheduling.enabled=false",
      "app.jwks-refresh-ms=3600000",
      "llm.evaluations.resume-delay-ms=3600000",
      "llm.evaluation.deferred-retry.delay-ms=3600000",
      "llm.evaluation.deferred-retry.initial-delay-ms=3600000",
      "llm.shadow.enabled=false",
      "llm.shadow.dispatch-delay-ms=3600000",
      "llm.rag.worker-delay-ms=3600000",
      "llm.rag.worker-initial-delay-ms=3600000",
      "llm.moderation.policy.refresh-enabled=false",
      "llm.provider.fake.enabled=true",
      "llm.consumption.async-persist=false",
      "llm.notifications.enabled=true",
      "llm.kafka.enabled=false",
      "llm.notifications.recipients-path=/api/users/recipients",
      "llm.notifications.recipients-service-token=test-token"
    })
@SpringBootTest(
    properties = {
      "llm.notifications.enabled=true",
      "llm.kafka.enabled=false",
      "llm.calibrations.dispatch-delay-ms=3600000",
      "llm.moderation.queue.poll-delay-ms=3600000"
    })
class DeferredEvaluationScopeNotifierIT extends AbstractIntegrationIT {

  /** Traza W3C válida y fija para las aserciones de correlación del outbox. */
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  /** Servicio de evaluación cableado con el notificador de alcance de producción. */
  @Autowired private AttemptEvaluationService evaluation;

  /** Reintenta un claim vencido sin repetir la inferencia inicial. */
  @Autowired private DeferredEvaluationRetryWorker retryWorker;

  /** Puerto de outbox real, para probar el segundo cerrojo de idempotencia. */
  @Autowired private NotificationPort notificationPort;

  /** Alcance de cohortes persistido del incidente, leído por el listener en el replay. */
  @Autowired private IncidentAffectedCoursesPort affectedCourses;

  /** Destino de eventos inválidos, inyectado en el listener instanciado a mano. */
  @Autowired private DeadLetterPublisher deadLetterPublisher;

  /** Gestor de transacciones, para replicar la transacción del consumidor. */
  @Autowired private PlatformTransactionManager transactionManager;

  /** Modelo evaluador simulado: el IT fuerza la indisponibilidad sin red. */
  @MockitoBean private ModelInvocationService models;

  /** Directorio de destinatarios simulado: el IT controla qué devuelve o si falla. */
  @MockitoBean private RecipientDirectoryPort recipients;

  /** Intentos diferidos creados por el test, para limpiarlos al final. */
  private final List<UUID> deferredAttempts = new ArrayList<>();

  /** Incidentes creados por el test, para cerrarlos al final. */
  private final List<UUID> openedIncidents = new ArrayList<>();

  /** Aísla el test de incidentes OPEN dejados por otras clases sobre la misma base. */
  @BeforeEach
  void isolateOpenIncidents() {
    jdbc.update(
        "update llm.evaluator_incidents set status = 'RESOLVED', resolved_at = now()"
            + " where status = 'OPEN'");
  }

  /** No deja filas propias que interfieran con los ITs siguientes. */
  @AfterEach
  void cleanUp() {
    for (UUID attemptId : deferredAttempts) {
      jdbc.update("delete from llm.deferred_evaluation_failures where attempt_id = ?", attemptId);
      jdbc.update("delete from llm.deferred_evaluations where attempt_id = ?", attemptId);
    }
    for (UUID incidentId : openedIncidents) {
      jdbc.update(
          "update llm.evaluator_incidents set status = 'RESOLVED', resolved_at = now()"
              + " where id = ?",
          incidentId);
    }
  }

  @Test
  @DisplayName("una cohorte nueva en un incidente abierto recibe aviso ADMIN y TEACHER")
  void notifiesAdminAndTeacherForANewCohortJoiningAnOpenIncident() {
    UUID cohortA = UUID.randomUUID();
    UUID incidentId = seedOpenIncidentWithAffectedCohort(cohortA);
    UUID cohortB = UUID.randomUUID();
    UUID attemptB = newDeferredAttempt();
    UUID adminId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    modelIsDown();
    stubDirectory(cohortB, adminId, teacherId);

    EvaluationOutcome outcome = evaluateInTransaction(attemptB, cohortB);

    assertThat(outcome).isEqualTo(EvaluationOutcome.DEFERRED);
    List<Map<String, Object>> rowsForB = notificationRows(cohortB);
    assertThat(rowsForB).hasSize(2);
    assertThat(rowsForB)
        .extracting(row -> row.get("recipientRole"))
        .containsExactlyInAnyOrder("ADMIN", "TEACHER");
    assertThat(rowsForB)
        .extracting(row -> row.get("recipientId"))
        .containsExactlyInAnyOrder(adminId.toString(), teacherId.toString());
    assertThat(rowsForB)
        .allSatisfy(
            row -> {
              assertThat(row.get("sourceEventId")).isEqualTo(incidentId.toString());
              assertThat(row.get("notificationKind")).isEqualTo("EVALUATOR_UNAVAILABLE");
            });
    // La cohorte A ya estaba en el alcance del incidente: no se la vuelve a avisar.
    assertThat(notificationRows(cohortA)).isEmpty();
  }

  @Test
  @DisplayName("reprocesar E0 tras sumarse la cohorte B deja una sola solicitud por destinatario")
  void replayingTheOpeningEventAfterACohortJoinsDoesNotDuplicateItsNotifications() {
    // H3: la identidad de origen se unifica en el incidente, así que el replay
    // del evento que abrió el incidente no reintroduce el aviso de la cohorte B.
    UUID cohortA = UUID.randomUUID();
    UUID incidentId = seedOpenIncidentWithAffectedCohort(cohortA);
    UUID adminA = UUID.randomUUID();
    UUID teacherA = UUID.randomUUID();
    stubDirectory(cohortA, adminA, teacherA);

    UUID cohortB = UUID.randomUUID();
    UUID attemptB = newDeferredAttempt();
    UUID adminB = UUID.randomUUID();
    UUID teacherB = UUID.randomUUID();
    stubDirectory(cohortB, adminB, teacherB);

    IncidentNotificationListener listener =
        new IncidentNotificationListener(
            recipients, affectedCourses, notificationPort, deadLetterPublisher, json,
            new CorrelationFactory());
    UUID openingEventId = UUID.randomUUID();
    String openingEvent = unavailableEnvelope(openingEventId, incidentId, cohortA);

    // E0 original: sólo la cohorte A está persistida en el alcance del incidente.
    replayInTransaction(listener, openingEvent, cohortA);
    assertThat(notificationRows(cohortA)).hasSize(2);

    // Camino de producción normal: B se suma al incidente ya abierto (D-111/D-112).
    modelIsDown();
    assertThat(evaluateInTransaction(attemptB, cohortB)).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(notificationRows(cohortB)).hasSize(2);

    // Replay del mismo E0 (rebalance/restart/reset): A y B ya fueron avisadas.
    replayInTransaction(listener, openingEvent, cohortA);

    assertThat(notificationRows(cohortA)).hasSize(2);
    List<Map<String, Object>> rowsForB = notificationRows(cohortB);
    assertThat(rowsForB).hasSize(2);
    assertThat(rowsForB)
        .extracting(row -> row.get("recipientId"))
        .containsExactlyInAnyOrder(adminB.toString(), teacherB.toString());
    assertThat(rowsForB)
        .extracting(row -> row.get("recipientRole"))
        .containsExactlyInAnyOrder("ADMIN", "TEACHER");
  }

  @Test
  @DisplayName("reintentar el diferimiento y reinsertar la misma fila no duplica el outbox")
  void retryingTheSameDeferralAndReRequestingTheOutboxRowDoesNotDuplicate() {
    UUID cohortA = UUID.randomUUID();
    UUID incidentId = seedOpenIncidentWithAffectedCohort(cohortA);
    UUID cohortB = UUID.randomUUID();
    UUID attemptB = newDeferredAttempt();
    UUID adminId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    modelIsDown();
    stubDirectory(cohortB, adminId, teacherId);

    evaluateInTransaction(attemptB, cohortB);
    assertThat(notificationRows(cohortB)).hasSize(2);

    // Reintento de la misma operación de producción: la cohorte B ya quedó
    // persistida en el alcance del incidente y el notificador no la re-avisa.
    evaluateInTransaction(attemptB, cohortB);
    assertThat(notificationRows(cohortB)).hasSize(2);

    // Segundo cerrojo: aunque el notificador reinsertara la solicitud, la PK
    // determinística del outbox la descarta con on conflict (event_id) do nothing.
    NotificationRequest repeated =
        new NotificationRequest(
            incidentId, Kind.EVALUATOR_UNAVAILABLE, cohortB, adminId, Role.ADMIN, incidentId);
    Boolean inserted =
        new TransactionTemplate(transactionManager)
            .execute(
                status ->
                    notificationPort.request(
                        repeated, new NotificationPort.Correlation("req-d111-idem", TRACEPARENT)));
    assertThat(inserted).isFalse();
    assertThat(notificationRows(cohortB)).hasSize(2);
  }

  @Test
  @DisplayName("si el directorio falla, el claim conserva el intento y el worker reintenta sin aviso parcial")
  void directoryFailureRollsBackTheDeferralAndRetrySucceeds() {
    UUID cohortA = UUID.randomUUID();
    UUID incidentId = seedOpenIncidentWithAffectedCohort(cohortA);
    UUID cohortB = UUID.randomUUID();
    UUID attemptB = newDeferredAttempt();
    UUID adminId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    modelIsDown();
    // ADMIN resuelve, TEACHER explota: el aviso parcial de ADMIN debe revertirse.
    when(recipients.resolve(eq(cohortB), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortB), eq(Role.TEACHER), isNull(), any()))
        .thenThrow(new TransientNotificationException("RECIPIENT_DIRECTORY_UNAVAILABLE",
            new IllegalStateException("directory down")));

    assertThatThrownBy(() -> evaluateInTransaction(attemptB, cohortB))
        .isInstanceOf(TransientNotificationException.class);

    // El claim inicial durable sobrevive; el outbox parcial se revierte.
    assertThat(deferredRowCount(attemptB)).isEqualTo(1);
    assertThat(jdbc.queryForObject(
        "select state from llm.deferred_evaluations where attempt_id = ?", String.class, attemptB))
        .isEqualTo("RUNNING");
    assertThat(notificationRows(cohortB)).isEmpty();
    assertThat(incidentStatus(incidentId)).isEqualTo("OPEN");

    // Al vencer el lease, el worker recupera el mismo intento sin un segundo despacho inicial.
    when(recipients.resolve(eq(cohortB), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of(teacherId));
    jdbc.update("update llm.deferred_evaluations set lease_until = now() - interval '1 second'"
        + " where attempt_id = ?", attemptB);
    retryWorker.retryDue();

    assertThat(deferredRowCount(attemptB)).isEqualTo(1);
    assertThat(notificationRows(cohortB)).hasSize(2);
  }

  /** Persiste un incidente OPEN y la cohorte ya asociada a su alcance.
   * @param cohortId cohorte que abrió el incidente y ya está en {@code deferred_evaluations}
   * @return el id del incidente abierto */
  private UUID seedOpenIncidentWithAffectedCohort(UUID cohortId) {
    ownCourse(cohortId);
    UUID incidentId = UUID.randomUUID();
    openedIncidents.add(incidentId);
    jdbc.update(
        "insert into llm.evaluator_incidents (organization_id, id, status, reason_code, opened_at)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'OPEN', 'MODEL_UNAVAILABLE', now())",
        incidentId);
    UUID attemptId = newDeferredAttempt();
    jdbc.update(
        "insert into llm.deferred_evaluations"
            + " (attempt_id, course_cohort_id, learner_id, transcript, state, incident_id, last_reason,"
            + " organization_id)"
            + " values (?, ?, ?, '[]'::jsonb, 'DEFERRED', ?, 'MODEL_UNAVAILABLE',"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        attemptId,
        cohortId,
        UUID.randomUUID(),
        incidentId);
    return incidentId;
  }

  /** Registra y devuelve un intento aleatorio que el test limpiará. */
  private UUID newDeferredAttempt() {
    UUID attemptId = UUID.randomUUID();
    deferredAttempts.add(attemptId);
    return attemptId;
  }

  /** Ejecuta el camino de producción sin transacción exterior.
   * @param attemptId intento a evaluar
   * @param cohortId cohorte del intento
   * @return el resultado de la evaluación */
  private EvaluationOutcome evaluateInTransaction(UUID attemptId, UUID cohortId) {
    ownCourse(cohortId);
    ClosedAttempt attempt =
        new ClosedAttempt(
            attemptId, cohortId, UUID.randomUUID(), UUID.randomUUID(),
            json.createArrayNode().add("mensaje"));
    return evaluation.evaluate(attempt);
  }

  /** Fuerza el diferimiento por indisponibilidad del evaluador sin llamar a la red. */
  private void modelIsDown() {
    when(models.invoke(
        eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), anyList()))
        .thenThrow(new ProviderUnavailableException("evaluator caído"));
  }

  /** @param cohortId cohorte a resolver
   * @param adminId destinatario ADMIN
   * @param teacherId destinatario TEACHER */
  private void stubDirectory(UUID cohortId, UUID adminId, UUID teacherId) {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of(teacherId));
  }

  /** Reprocesa un envelope por el listener dentro de una transacción, replicando
   * el límite transaccional del consumidor que exige el outbox.
   * @param listener listener de incidentes instanciado por el test
   * @param envelope envelope crudo del evento a reprocesar
   * @param key clave Kafka del evento, que declara la cohorte del hecho */
  private void replayInTransaction(
      IncidentNotificationListener listener, String envelope, UUID key) {
    new TransactionTemplate(transactionManager)
        .execute(
            status -> {
              listener.onMessage(envelope, key.toString(), "req-replay", TRACEPARENT);
              return null;
            });
  }

  /** @param eventId identificador del evento Kafka original a reprocesar
   * @param incidentId incidente abierto referenciado por el evento
   * @param cohortId cohorte declarada en la clave y el payload del evento
   * @return el envelope crudo {@code EVALUATOR_UNAVAILABLE} que consume el listener */
  private String unavailableEnvelope(UUID eventId, UUID incidentId, UUID cohortId) {
    return "{\"event_id\":\""
        + eventId
        + "\",\"event_type\":\"EVALUATOR_UNAVAILABLE\",\"producer\":\"llm-service\",\"payload\":{"
        + "\"incident_id\":\""
        + incidentId
        + "\",\"reason_code\":\"MODEL_UNAVAILABLE\",\"course_cohort_id\":\""
        + cohortId
        + "\"}}";
  }

  /** @param cohortId cohorte a consultar
   * @return las solicitudes NOTIFICATION_REQUESTED del outbox para esa cohorte */
  private List<Map<String, Object>> notificationRows(UUID cohortId) {
    return jdbc.queryForList(
        "select payload->>'recipientRole' as recipientRole,"
            + " payload->>'recipientId' as recipientId,"
            + " payload->>'sourceEventId' as sourceEventId,"
            + " payload->>'notificationKind' as notificationKind"
            + " from llm.event_outbox"
            + " where event_type = 'NOTIFICATION_REQUESTED'"
            + " and payload->>'courseCohortId' = ?",
        cohortId.toString());
  }

  /** @param attemptId intento a contar
   * @return cuántas filas de la cola diferida quedaron para el intento */
  private int deferredRowCount(UUID attemptId) {
    return jdbc.queryForObject(
        "select count(*) from llm.deferred_evaluations where attempt_id = ?",
        Integer.class,
        attemptId);
  }

  /** @param incidentId incidente a consultar
   * @return el estado persistido del incidente */
  private String incidentStatus(UUID incidentId) {
    return jdbc.queryForObject(
        "select status from llm.evaluator_incidents where id = ?", String.class, incidentId);
  }
}

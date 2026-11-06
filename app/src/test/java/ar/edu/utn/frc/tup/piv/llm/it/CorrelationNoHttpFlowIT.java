package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRelay;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer.RetryExhaustedNotificationListener;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.event.ListenerContainerIdleEvent;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * H7: un camino sin HTTP (worker/scheduler) no debe romper la correlación. El
 * productor deriva {@code requestId}/{@code traceparent} determinísticamente del
 * {@code eventId}, el relay los publica como headers válidos (nunca {@code ""}) y
 * el listener los propaga intactos a la notificación durable. Se verifica que el
 * {@code trace-id} del primer evento sobrevive hasta {@code NOTIFICATION_REQUESTED}.
 */
@SpringBootTest(properties = {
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
    "llm.kafka.enabled=true",
    "spring.kafka.listener.idle-event-interval=100ms",
    "llm.notifications.enabled=true",
    "llm.notifications.retry-backoff-ms=10",
    "llm.notifications.recipients-path=/api/users/recipients",
    "llm.notifications.recipients-service-token=test-token",
    "llm.calibrations.dispatch-delay-ms=3600000",
    "llm.moderation.queue.poll-delay-ms=3600000",
    "llm.kafka.outbox-poll-ms=3600000",
    "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(partitions = 1, topics = {"llm.events", "practice-events", "moderation-events"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(CorrelationNoHttpFlowIT.ListenerReadiness.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class CorrelationNoHttpFlowIT extends AbstractIntegrationIT {

  /** Tiempo máximo de espera a que el listener consuma y notifique. */
  private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(30);
  /** Intervalo de sondeo entre reintentos. */
  private static final long POLL_INTERVAL_MS = 25L;

  /** Directorio de destinatarios simulado: el IT controla quién recibe el aviso. */
  @MockitoBean private RecipientDirectoryPort recipients;

  /** Productor real, sin request HTTP que pueble el MDC. */
  @Autowired private KafkaEventProducer producer;

  /** Relay real que publica el outbox a Kafka. */
  @Autowired private EventOutboxRelay relay;

  /** Gestor de transacciones, para replicar la transacción de negocio del hecho. */
  @Autowired private PlatformTransactionManager transactionManager;

  /** Señal emitida en el hilo consumidor después de inicializar su posición. */
  private final ListenerReadiness readiness;

  /** Recibe la señal de arranque por constructor (AGENTS.md §4.B.2).
   * @param readinessParam señal de posición inicial del listener de reintentos */
  CorrelationNoHttpFlowIT(ListenerReadiness readinessParam) {
    this.readiness = readinessParam;
  }

  /** Espera la posición inicial, no solo la asignación visible desde otro hilo. */
  @org.junit.jupiter.api.BeforeEach
  void waitForTheLlmEventsListenerPosition() throws InterruptedException {
    assertThat(readiness.ready.await(WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
        .as("el listener de reintentos inicializó su posición antes de publicar")
        .isTrue();
  }

  /** Observa un poll vacío con partición asignada; conserva auto.offset.reset=latest.
   * Solo sincroniza el grupo de reintentos porque es el único consumidor de
   * {@code llm.events} que procesa {@code SCORE_DEFERRED_RETRY_EXHAUSTED}: si este IT
   * pasa a verificar otro listener {@code latest} del tópico, hay que esperar también
   * la posición de ese grupo o vuelve la carrera de publicar antes de inicializarla. */
  @TestConfiguration(proxyBeanMethods = false)
  static class ListenerReadiness {
    /** Grupo del listener de reintentos, leído de su constante para no duplicar el literal. */
    private static final String RETRY_EXHAUSTED_GROUP = (String) ReflectionTestUtils.getField(
        RetryExhaustedNotificationListener.class, "CONSUMER_GROUP");

    /** Barrera de inicio del único consumidor que produce los dos avisos esperados. */
    private final CountDownLatch ready = new CountDownLatch(1);

    /** Resuelve la posición desde el hilo consumidor antes de liberar al productor del test.
     * @param event poll vacío del listener */
    @EventListener
    void onIdle(ListenerContainerIdleEvent event) {
      if (ready.getCount() == 0) {
        return;
      }
      if (RETRY_EXHAUSTED_GROUP.equals(event.getConsumer().groupMetadata().groupId())
          && event.getTopicPartitions() != null && !event.getTopicPartitions().isEmpty()) {
        event.getTopicPartitions().forEach(event.getConsumer()::position);
        ready.countDown();
      }
    }
  }

  @Test
  void aNoHttpEventKeepsItsTraceIdUntilTheDurableNotification() throws Exception {
    UUID cohortId = UUID.randomUUID();
    UUID attemptId = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    seedDeferredScope(attemptId, cohortId);
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any(Correlation.class)))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any(Correlation.class)))
        .thenReturn(List.of(teacherId));

    UUID eventId = enqueueWithoutHttp(cohortId, attemptId);

    Map<String, Object> firstEvent = firstEventCorrelation(eventId);
    String requestId = (String) firstEvent.get("request_id");
    String traceparent = (String) firstEvent.get("traceparent");
    assertThat(requestId).isEqualTo(eventId.toString());
    assertThat(traceparent).isEqualTo(CorrelationFactory.deriveTraceparent(eventId));

    relay.publishPending();

    List<Map<String, Object>> notifications = awaitNotifications(eventId);
    assertThat(notifications).hasSize(2);
    assertThat(notifications).allSatisfy(notification -> {
      assertThat(notification.get("request_id")).isEqualTo(requestId);
      assertThat(notification.get("traceparent")).isEqualTo(traceparent);
    });
  }

  /** Encola el evento del hecho sin request HTTP, como lo haría el worker.
   * @param cohortId cohorte/partición del hecho
   * @param attemptId intento diferido que agotó reintentos
   * @return el {@code eventId} generado por el productor */
  private UUID enqueueWithoutHttp(UUID cohortId, UUID attemptId) {
    MDC.clear();
    return new TransactionTemplate(transactionManager)
        .execute(
            status ->
                producer.enqueue(
                    KafkaTopics.LLM_EVENTS,
                    cohortId.toString(),
                    KafkaTopics.SCORE_DEFERRED_RETRY_EXHAUSTED,
                    Map.of(
                        "attempt_id", attemptId.toString(),
                        "course_cohort_id", cohortId.toString(),
                        "learner_id", UUID.randomUUID().toString(),
                        "attempt_count", 5)));
  }

  /** Persiste el alcance que el listener de reintentos necesita para notificar.
   * @param attemptId intento diferido
   * @param cohortId cohorte dueña del intento */
  private void seedDeferredScope(UUID attemptId, UUID cohortId) {
    jdbc.update("""
        insert into llm.deferred_evaluations
          (attempt_id, course_cohort_id, learner_id, transcript, state, last_reason, organization_id)
        values (?, ?, ?, null, 'RETRY_EXHAUSTED', 'MODEL_UNAVAILABLE',
                'a0000000-0000-4000-8000-000000000001'::uuid)
        """, attemptId, cohortId, UUID.randomUUID());
  }

  /** @param eventId evento recién encolado
   * @return la correlación persistida en su fila del outbox */
  private Map<String, Object> firstEventCorrelation(UUID eventId) {
    return jdbc.queryForMap(
        "select request_id, traceparent from llm.event_outbox where event_id = ?", eventId);
  }

  /** @param eventId evento origen del aviso
   * @return las filas {@code NOTIFICATION_REQUESTED} con su correlación */
  private List<Map<String, Object>> awaitNotifications(UUID eventId) throws InterruptedException {
    long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
    List<Map<String, Object>> rows = List.of();
    while (System.nanoTime() < deadline) {
      rows = notifications(eventId);
      if (rows.size() >= 2) {
        return rows;
      }
      Thread.sleep(POLL_INTERVAL_MS);
    }
    return rows;
  }

  /** @param eventId evento origen del aviso
   * @return las filas {@code NOTIFICATION_REQUESTED} de ese evento */
  private List<Map<String, Object>> notifications(UUID eventId) {
    return jdbc.queryForList("""
        select request_id, traceparent from llm.event_outbox
        where event_type = 'NOTIFICATION_REQUESTED' and payload->>'sourceEventId' = ?
        """, eventId.toString());
  }
}

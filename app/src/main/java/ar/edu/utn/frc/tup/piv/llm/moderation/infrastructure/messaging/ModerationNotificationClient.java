package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionDomainEvent;
import java.time.OffsetDateTime;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Cliente saliente hacia {@code notifications-service} (LLM-S12-H02 / T4 /
 * CA5). Reutiliza el {@link RestClient} de Gateway ya configurado en {@code
 * HttpClientConfig} (mismo patrón M2M que el resto de las llamadas salientes de
 * este servicio: nunca se llama directo a otro microservicio, todo pasa por el
 * Gateway). */
@Component
public class ModerationNotificationClient {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationNotificationClient.class);

  /** Cliente HTTP del Gateway ya configurado, único punto M2M de salida hacia
   * otros servicios. */
  private final RestClient gatewayRestClient;
  /** Path del endpoint de eventos de moderación en {@code
   * notifications-service}. */
  private final String moderationEventsPath;
  /** Si el envío real de notificaciones está habilitado (false = modo mock/log). */
  private final boolean enabled;

  /** @param gatewayRestClientParam cliente HTTP del Gateway
   * @param moderationEventsPathParam path del endpoint de eventos */
  public ModerationNotificationClient(RestClient gatewayRestClientParam, String moderationEventsPathParam) {
    this(gatewayRestClientParam, moderationEventsPathParam, true);
  }

  /** @param gatewayRestClientParam cliente HTTP del Gateway
   * @param moderationEventsPathParam path del endpoint de eventos de moderación
   * @param enabledParam si el envío real de notificaciones está habilitado */
  @Autowired
  public ModerationNotificationClient(
      RestClient gatewayRestClientParam,
      @Value("${app.notifications.moderation-events-path:/api/notifications/v1/moderation-events}")
          String moderationEventsPathParam,
      @Value("${app.notifications.enabled:true}") boolean enabledParam) {
    this.gatewayRestClient = gatewayRestClientParam;
    this.moderationEventsPath = moderationEventsPathParam;
    this.enabled = enabledParam;
  }

  /** Notifica al alumno el desbloqueo de su mensaje. Falla en modo "best
   * effort": un error de notificaciones no debe revertir ni bloquear la
   * resolución del docente ya persistida, pero sí queda registrado en el LOG
   * para su seguimiento/alerta operativa.
   * @param event evento de desbloqueo a notificar */
  public void notifyMessageUnblocked(ModerationResolutionDomainEvent event) {
    if (!enabled) {
      LOG.info(
          "[MOCK] app.notifications.enabled=false: notificación NO enviada "
              + "[eventId={}, messageId={}, userId={}, resolution={}]",
          event.getEventId(),
          event.getMessageId(),
          event.getUserId(),
          event.getResolution());
      return;
    }
    Map<String, Object> payload =
        Map.ofEntries(
            Map.entry("eventId", event.getEventId()),
            Map.entry("eventType", event.getEventType()),
            Map.entry("version", event.getVersion()),
            Map.entry(
                "occurredAt",
                event.getOccurredAt() != null ? event.getOccurredAt() : OffsetDateTime.now()),
            Map.entry("producer", event.getProducer()),
            Map.entry("messageId", event.getMessageId()),
            Map.entry("incidentId", event.getIncidentId()),
            Map.entry("courseId", event.getCourseId()),
            Map.entry("userId", event.getUserId()),
            Map.entry("resolvedBy", event.getResolvedBy()),
            Map.entry("resolution", event.getResolution()),
            Map.entry(
                "resolutionReason",
                event.getResolutionReason() == null ? "" : event.getResolutionReason()));

    try {
      gatewayRestClient
          .post()
          .uri(moderationEventsPath)
          .body(payload)
          .retrieve()
          .toBodilessEntity();
      LOG.info(
          "Notificación de desbloqueo enviada a notifications-service [eventId={}, messageId={},"
              + " userId={}]",
          event.getEventId(),
          event.getMessageId(),
          event.getUserId());
    } catch (RestClientException e) {
      LOG.warn(
          "No se pudo notificar a notifications-service el desbloqueo del mensaje "
              + "[eventId={}, messageId={}, userId={}]. Se continúa (best effort): {}",
          event.getEventId(),
          event.getMessageId(),
          event.getUserId(),
          e.getMessage());
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.IncidentAffectedCoursesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Encola la alerta de evaluador no disponible para una cohorte que se suma a un
 * incidente ya abierto (D-111/D-112). El evento {@code EVALUATOR_UNAVAILABLE} se
 * consume una sola vez: si la cohorte no estaba persistida en
 * {@code deferred_evaluations} al abrirse el incidente, ningún hecho posterior la
 * avisa. Este colaborador cierra esa brecha emitiendo la solicitud durable en el
 * outbox existente, sin crear un evento Kafka nuevo. */
@Service
public class DeferredEvaluationScopeNotifier {

  /** Logger de esta clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(DeferredEvaluationScopeNotifier.class);
  /** Roles operativos a los que se avisa un incidente del evaluador. */
  private static final List<Role> NOTIFIED_ROLES = List.of(Role.ADMIN, Role.TEACHER);

  /** Fábrica única de correlación: este camino no recibe cabeceras Kafka. */
  private final CorrelationFactory correlationFactory;
  /** Consulta las cohortes ya asociadas a cada incidente. */
  private final IncidentAffectedCoursesPort affectedCourses;
  /** Directorio autorizado que resuelve destinatarios por rol y alcance. */
  private final RecipientDirectoryPort recipients;
  /** Puerto que encola la notificación en el outbox del servicio. */
  private final NotificationPort notifications;
  /** Indica si el envío de notificaciones está habilitado. */
  private final boolean enabled;

  /** @param affectedCoursesParam cohortes persistidas de cada incidente
   * @param recipientsParam directorio autorizado de destinatarios
   * @param notificationsParam puerto de notificación durable
   * @param enabledParam bandera de habilitación de notificaciones
   * @param correlationFactoryParam fábrica única de correlación */
  public DeferredEvaluationScopeNotifier(
      IncidentAffectedCoursesPort affectedCoursesParam,
      RecipientDirectoryPort recipientsParam,
      NotificationPort notificationsParam,
      @Value("${llm.notifications.enabled:false}") boolean enabledParam,
      CorrelationFactory correlationFactoryParam) {
    this.correlationFactory = correlationFactoryParam;
    this.affectedCourses = affectedCoursesParam;
    this.recipients = recipientsParam;
    this.notifications = notificationsParam;
    this.enabled = enabledParam;
  }

  /** Notifica a admin y docentes de una cohorte que se suma a un incidente ya
   * abierto (D-111/D-112) antes de insertar la fila que la agrega, para no
   * repetir el aviso de una cohorte ya notificada.
   * @param incidentId incidente del evaluador ya abierto
   * @param courseCohortId cohorte que se suma al incidente
   * @return cantidad de solicitudes nuevas persistidas */
  @Transactional
  public int notifyCohortJoinedOpenIncident(UUID incidentId, UUID courseCohortId) {
    if (!enabled || incidentId == null || courseCohortId == null) {
      return 0;
    }
    List<UUID> affected = affectedCourses.findAffectedCourses(incidentId);
    if (affected != null && affected.contains(courseCohortId)) {
      LOG.debug(
          "Cohorte ya asociada al incidente; no se repite el aviso"
              + " [incidentId={}, courseCohortId={}]",
          incidentId,
          courseCohortId);
      return 0;
    }
    Correlation correlation = correlation(incidentId, courseCohortId);
    int persisted = 0;
    for (Role role : NOTIFIED_ROLES) {
      persisted += notifyRole(incidentId, courseCohortId, role, correlation);
    }
    LOG.info(
        "Alerta de evaluador no disponible encolada para cohorte agregada"
            + " [incidentId={}, courseCohortId={}]",
        incidentId,
        courseCohortId);
    return persisted;
  }

  /** Resuelve los destinatarios de un rol y encola una solicitud por cada uno.
   * @param incidentId incidente abierto
   * @param courseCohortId cohorte que se suma
   * @param role rol destinatario
   * @param correlation contexto de transporte
   * @return cantidad de solicitudes nuevas persistidas */
  private int notifyRole(
      UUID incidentId, UUID courseCohortId, Role role, Correlation correlation) {
    List<UUID> resolved = recipients.resolve(courseCohortId, role, null, correlation);
    Set<UUID> unique = resolved == null ? Set.of() : new LinkedHashSet<>(resolved);
    int persisted = 0;
    for (UUID recipientId : unique) {
      boolean stored =
          notifications.request(
              notification(incidentId, courseCohortId, recipientId, role), correlation);
      if (stored) {
        persisted++;
      }
    }
    return persisted;
  }

  /** @param incidentId incidente abierto
   * @param courseCohortId cohorte que se suma
   * @param recipientId destinatario resuelto
   * @param role rol destinatario
   * @return la solicitud durable de aviso */
  private static NotificationRequest notification(
      UUID incidentId, UUID courseCohortId, UUID recipientId, Role role) {
    return new NotificationRequest(
        incidentId,
        Kind.EVALUATOR_UNAVAILABLE,
        courseCohortId,
        recipientId,
        role,
        incidentId);
  }

  /** Inicia la correlación en el origen del hecho: este camino no recibe
   * cabeceras Kafka, así que la fábrica la deriva determinísticamente de la
   * identidad del incidente y la cohorte que se suma.
   * @param incidentId incidente abierto
   * @param courseCohortId cohorte que se suma
   * @return correlación válida y estable para el puerto de notificación */
  private Correlation correlation(UUID incidentId, UUID courseCohortId) {
    CorrelationFactory.Correlation resolved =
        correlationFactory.resolve(null, null, joinedIncidentEventId(incidentId, courseCohortId));
    return new Correlation(resolved.requestId(), resolved.traceparent());
  }

  /** Identidad determinista del hecho: la misma cohorte sumándose al mismo
   * incidente produce el mismo contexto de traza en un reintento.
   * @param incidentId incidente abierto
   * @param courseCohortId cohorte que se suma
   * @return UUID estable derivado de la identidad de negocio del hecho */
  private static UUID joinedIncidentEventId(UUID incidentId, UUID courseCohortId) {
    return UUID.nameUUIDFromBytes(
        ("llm.deferred-scope-event.v1/" + incidentId + "/" + courseCohortId)
            .getBytes(StandardCharsets.UTF_8));
  }
}

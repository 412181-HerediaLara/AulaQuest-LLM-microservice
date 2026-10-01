package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Un turno de una {@link Conversation} con metadatos de auditoría y origen.
 * @param id identificador del mensaje
 * @param conversationId conversación a la que pertenece el mensaje
 * @param rol emisor del turno ({@link #ROL_ALUMNO} o {@link #ROL_TUTOR})
 * @param contenido texto del mensaje
 * @param timestamp momento en que se emitió el mensaje
 * @param attemptId intento asociado
 * @param traceId traza o request ID
 * @param origen origen de la respuesta ('model', 'guardrail_input', 'guardrail_output', 'unavailable')
 * @param modelo modelo de IA utilizado
 * @param promptVersion versión del prompt utilizado
 * @param latenciaMs latencia en milisegundos de la invocación
 * @param motivoIncidente motivo del bloqueo o incidente ('jailbreak', 'fuga_solucion', etc.) */
public record Message(
    UUID id,
    UUID conversationId,
    String rol,
    String contenido,
    OffsetDateTime timestamp,
    UUID attemptId,
    String traceId,
    String origen,
    String modelo,
    String promptVersion,
    Long latenciaMs,
    String motivoIncidente) {

  /** Valor de {@link #rol} para un turno emitido por el alumno. */
  public static final String ROL_ALUMNO = "alumno";
  /** Valor de {@link #rol} para un turno emitido por el tutor. */
  public static final String ROL_TUTOR = "tutor";

  /** Origen: respuesta generada legítimamente por el modelo de IA. */
  public static final String ORIGEN_MODELO = "model";
  /** Origen: corte seguro por guardarraíl de entrada (intento de jailbreak). */
  public static final String ORIGEN_GUARDARRAIL_ENTRADA = "guardrail_input";
  /** Origen: reemplazo socrático por guardarraíl de salida (anti-fuga). */
  public static final String ORIGEN_GUARDARRAIL_SALIDA = "guardrail_output";
  /** Origen: respuesta degradada por indisponibilidad del proveedor. */
  public static final String ORIGEN_NO_DISPONIBLE = "unavailable";

  /** Motivo de incidente: detección de intento de manipulación o jailbreak. */
  public static final String INCIDENTE_JAILBREAK = "jailbreak";
  /** Motivo de incidente: detección de fuga de código o solución en la respuesta del modelo. */
  public static final String INCIDENTE_FUGA_SOLUCION = "fuga_solucion";
  /** Motivo de incidente: proveedor no disponible. */
  public static final String INCIDENTE_PROVEEDOR_NO_DISPONIBLE = "provider_unavailable";

  /** Constructor de compatibilidad con 5 campos básicos. */
  public Message(UUID id, UUID conversationId, String rol, String contenido, OffsetDateTime timestamp) {
    this(id, conversationId, rol, contenido, timestamp, null, null, null, null, null, null, null);
  }

  /** @param conversationId conversación a la que pertenece el mensaje
   * @param rol emisor del turno
   * @param contenido texto del mensaje
   * @return un mensaje nuevo, con id generado y timestamp actual */
  public static Message de(UUID conversationId, String rol, String contenido) {
    return new Message(UUID.randomUUID(), conversationId, rol, contenido, OffsetDateTime.now());
  }

  /** Crea un turno de alumno con intento y traza. */
  public static Message deAlumno(
      UUID conversationId, String contenido, UUID attemptId, String traceId) {
    return new Message(
        UUID.randomUUID(),
        conversationId,
        ROL_ALUMNO,
        contenido,
        OffsetDateTime.now(),
        attemptId,
        traceId,
        null,
        null,
        null,
        null,
        null);
  }

  /** Crea un turno de tutor con sus metadatos completos de auditoría y origen. */
  public static Message deTutor(
      UUID conversationId,
      String contenido,
      UUID attemptId,
      String traceId,
      String origen,
      String modelo,
      String promptVersion,
      Long latenciaMs,
      String motivoIncidente) {
    return new Message(
        UUID.randomUUID(),
        conversationId,
        ROL_TUTOR,
        contenido,
        OffsetDateTime.now(),
        attemptId,
        traceId,
        origen,
        modelo,
        promptVersion,
        latenciaMs,
        motivoIncidente);
  }

  /** Crea un turno de tutor sin attemptId ni traceId explícitos. */
  public static Message deTutor(
      UUID conversationId,
      String contenido,
      String origen,
      String modelo,
      String promptVersion,
      Long latenciaMs,
      String motivoIncidente) {
    return deTutor(
        conversationId,
        contenido,
        null,
        null,
        origen,
        modelo,
        promptVersion,
        latenciaMs,
        motivoIncidente);
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Un turno de una {@link Conversation} con metadatos de auditoría.
 * @param core datos base del mensaje
 * @param audit metadatos de auditoría
 * @param execution datos de ejecución del modelo */
public record Message(
    @JsonUnwrapped Core core,
    @JsonUnwrapped Audit audit,
    @JsonUnwrapped Execution execution) {

  /** Valor de {@link #rol} para un turno emitido por el alumno. */
  public static final String ROL_ALUMNO = "alumno";
  /** Valor de {@link #rol} para un turno emitido por el tutor. */
  public static final String ROL_TUTOR = "tutor";

  /** Origen: respuesta generada legítimamente por el modelo de IA. */
  public static final String ORIGEN_MODELO = "model";
  /** Origen: corte seguro por guardarraíl de entrada. */
  public static final String ORIGEN_GUARDARRAIL_ENTRADA = "guardrail_input";
  /** Origen: reemplazo socrático por guardarraíl de salida (anti-fuga). */
  public static final String ORIGEN_GUARDARRAIL_SALIDA = "guardrail_output";
  /** Origen: respuesta degradada por indisponibilidad del proveedor. */
  public static final String ORIGEN_NO_DISPONIBLE = "unavailable";
  /** Origen: pregunta del tutor sin IA, elegida por reglas de un catálogo. */
  public static final String ORIGEN_REGLAS = "rules";

  /** Motivo de incidente: detección de intento de manipulación. */
  public static final String INCIDENTE_JAILBREAK = "jailbreak";
  /** Motivo de incidente: la respuesta coincidía con la solución de referencia. */
  public static final String INCIDENTE_FUGA_SOLUCION = "fuga_solucion";
  /** Motivo de incidente: la respuesta tenía forma de código y se reemplazó toda. */
  public static final String INCIDENTE_CODIGO_REEMPLAZADO = "codigo_reemplazado";
  /** Motivo de incidente: proveedor no disponible. */
  public static final String INCIDENTE_PROVEEDOR_NO_DISPONIBLE = "provider_unavailable";
  /** Motivo de incidente: código ocultado en respuesta de salida. */
  public static final String INCIDENTE_CODIGO_OCULTO = "codigo_oculto";

  /** @param reason motivo por el que actuó el guardarraíl de salida
   * @return el motivo de incidente que se guarda con el mensaje */
  public static String incidenteDeSalida(OutputAntiLeakGuard.Reason reason) {
    return switch (reason) {
      case SOLUTION -> INCIDENTE_FUGA_SOLUCION;
      case CODE -> INCIDENTE_CODIGO_REEMPLAZADO;
      case CODE_HIDDEN -> INCIDENTE_CODIGO_OCULTO;
    };
  }

  /** @param id id
   * @param conversationId conversación
   * @param rol rol
   * @param contenido contenido
   * @param timestamp timestamp */
  public record Core(
      UUID id,
      UUID conversationId,
      String rol,
      String contenido,
      OffsetDateTime timestamp) { }

  /** @param attemptId intento
   * @param traceId traza
   * @param origen origen */
  public record Audit(
      UUID attemptId,
      String traceId,
      String origen) {
    /** Instancia vacía. */
    public static final Audit EMPTY = new Audit(null, null, null);
  }

  /** @param modelo modelo
   * @param promptVersion versión
   * @param latenciaMs latencia
   * @param motivoIncidente incidente */
  public record Execution(
      String modelo,
      String promptVersion,
      Long latenciaMs,
      String motivoIncidente) {
    /** Instancia vacía. */
    public static final Execution EMPTY = new Execution(null, null, null, null);
  }

  /** @param attemptId intento
   * @param traceId traza
   * @param modelo modelo
   * @param promptVersion versión
   * @param latenciaMs latencia
   * @param motivoIncidente incidente */
  public record AuditMetadata(
      UUID attemptId,
      String traceId,
      String modelo,
      String promptVersion,
      Long latenciaMs,
      String motivoIncidente) {
    /** Instancia vacía sin metadatos. */
    public static final AuditMetadata EMPTY =
        new AuditMetadata(null, null, null, null, null, null);
  }

  /** Constructor de compatibilidad con 5 campos básicos.
   * @param idParam id
   * @param conversationIdParam conversación
   * @param rolParam rol
   * @param contenidoParam contenido
   * @param timestampParam timestamp */
  public Message(
      UUID idParam,
      UUID conversationIdParam,
      String rolParam,
      String contenidoParam,
      OffsetDateTime timestampParam) {
    this(
        new Core(idParam, conversationIdParam, rolParam, contenidoParam, timestampParam),
        Audit.EMPTY,
        Execution.EMPTY);
  }

  /** @return identificador */
  public UUID id() {
    return core != null ? core.id() : null;
  }

  /** @return conversación */
  public UUID conversationId() {
    return core != null ? core.conversationId() : null;
  }

  /** @return rol */
  public String rol() {
    return core != null ? core.rol() : null;
  }

  /** @return contenido */
  public String contenido() {
    return core != null ? core.contenido() : null;
  }

  /** @return timestamp */
  public OffsetDateTime timestamp() {
    return core != null ? core.timestamp() : null;
  }

  /** @return attemptId */
  public UUID attemptId() {
    return audit != null ? audit.attemptId() : null;
  }

  /** @return traceId */
  public String traceId() {
    return audit != null ? audit.traceId() : null;
  }

  /** @return origen */
  public String origen() {
    return audit != null ? audit.origen() : null;
  }

  /** @return modelo */
  public String modelo() {
    return execution != null ? execution.modelo() : null;
  }

  /** @return promptVersion */
  public String promptVersion() {
    return execution != null ? execution.promptVersion() : null;
  }

  /** @return latenciaMs */
  public Long latenciaMs() {
    return execution != null ? execution.latenciaMs() : null;
  }

  /** @return motivoIncidente */
  public String motivoIncidente() {
    return execution != null ? execution.motivoIncidente() : null;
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
        new Core(UUID.randomUUID(), conversationId, ROL_ALUMNO, contenido, OffsetDateTime.now()),
        new Audit(attemptId, traceId, null),
        Execution.EMPTY);
  }

  /** Crea un turno de tutor con sus metadatos completos de auditoría y origen.
   * @param conversationId conversación
   * @param contenido texto del turno
   * @param origen origen de la respuesta
   * @param metadata metadatos de ejecución y auditoría
   * @return mensaje de tutor */
  public static Message deTutor(
      UUID conversationId,
      String contenido,
      String origen,
      AuditMetadata metadata) {
    var meta = metadata != null ? metadata : AuditMetadata.EMPTY;
    return new Message(
        new Core(UUID.randomUUID(), conversationId, ROL_TUTOR, contenido, OffsetDateTime.now()),
        new Audit(meta.attemptId(), meta.traceId(), origen),
        new Execution(
            meta.modelo(),
            meta.promptVersion(),
            meta.latenciaMs(),
            meta.motivoIncidente()));
  }

  /** Crea una copia del mensaje ocultando metadatos internos para alumnos.
   * @return mensaje con metadatos de auditoría omitidos */
  public Message paraAlumno() {
    return new Message(
        this.core,
        new Audit(audit != null ? audit.attemptId() : null, null, null),
        Execution.EMPTY);
  }
}

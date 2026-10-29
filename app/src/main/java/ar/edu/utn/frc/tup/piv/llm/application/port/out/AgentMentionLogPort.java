package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Registro de las menciones al @agente y su resultado (LLM-S18-H01, #4049). */
public interface AgentMentionLogPort {
  /** Resultado de una mención reservada y todavía en proceso (#6686). */
  String PROCESSING = "processing";

  /** Guarda el resultado final; completa la reserva del mismo
   * {@code messageId} si la hay y nunca pisa un resultado ya final.
   * @param entry mención y su resultado */
  void record(Entry entry);

  /** Reserva el {@code messageId} con resultado {@link #PROCESSING} (#6686).
   * También retoma una reserva vencida o un {@code quota_exceeded} de un
   * día UTC anterior, siempre de la misma cohorte.
   * @param pending mención a reservar (su {@code outcome} se ignora)
   * @return {@code true} si este pedido quedó dueño del mensaje */
  boolean claim(Entry pending);

  /** Reserva una identidad financiera completa; adaptadores antiguos fallan cerrados.
   * @param pending mención
   * @param protection identidad y propietario
   * @return si se adquirió la reserva */
  default boolean claimProtected(Entry pending, Protection protection) {
    throw new UnsupportedOperationException("El registro no soporta identidad económica");
  }

  /** @param entry resultado
   * @param protection propietario y error financiero opcional
   * @return si se completó la reserva propia */
  default boolean recordProtected(Entry entry, Protection protection) {
    throw new UnsupportedOperationException("El registro no soporta fencing económico");
  }

  /** @param messageId mensaje
   * @param protection propietario de la reserva */
  default void releaseProtected(String messageId, Protection protection) {
    throw new UnsupportedOperationException("El registro no soporta fencing económico");
  }

  /** @param fingerprint huella completa
   * @param token propietario de esta ejecución
   * @param economicError código seguro, nunca texto de proveedor */
  record Protection(String fingerprint, UUID token, String economicError) { }

  /** Libera una reserva que no llegó a un resultado (error inesperado).
   * @param messageId id del mensaje del chat */
  void release(String messageId);

  /** Borra un lote de menciones anteriores al corte.
   * @param cutoff instante límite (exclusivo)
   * @param batchSize máximo de filas a borrar
   * @return filas borradas */
  int purgeOlderThan(OffsetDateTime cutoff, int batchSize);

  /** Resultado ya guardado de una mención, para repetirlo (#6686).
   * @param messageId id del mensaje del chat
   * @return la fila registrada, o vacío si todavía no se procesó */
  Optional<Recorded> find(String messageId);

  /** @param courseCohortId curso-cohorte con que se registró
   * @param outcome resultado registrado ({@code answered}, ...)
   * @param replyText respuesta publicada; solo si fue respondida
   * @param citations fuentes de la respuesta publicada
   * @param recordedAt instante del registro o de la reserva
   * @param identity identidad financiera, ausente en historia */
  record Recorded(
      UUID courseCohortId,
      String outcome,
      String replyText,
      List<Citation> citations,
      OffsetDateTime recordedAt,
      FinancialIdentity identity) {
    /** Compatibilidad con fixtures y registros anteriores.
     * @param course cohorte
     * @param outcomeParam resultado
     * @param reply respuesta
     * @param sources citas
     * @param at fecha */
    public Recorded(UUID course, String outcomeParam, String reply, List<Citation> sources, OffsetDateTime at) {
      this(course, outcomeParam, reply, sources, at, null);
    }
    /** Copia defensivamente las citas. */
    public Recorded {
      citations = List.copyOf(Objects.requireNonNullElse(citations, List.of()));
    }

    /** @return {@code true} si otro pedido la está procesando */
    public boolean inProgress() {
      return PROCESSING.equals(outcome);
    }

    /** @return alumno autenticado, ausente en filas históricas */
    public UUID actorUserId() {
      return identity == null ? null : identity.actorUserId();
    }

    /** @return huella completa, ausente en filas históricas */
    public String fingerprint() {
      return identity == null ? null : identity.fingerprint();
    }

    /** @return rechazo financiero persistido */
    public String economicError() {
      return identity == null ? null : identity.economicError();
    }
  }

  /** @param actorUserId alumno
   * @param fingerprint identidad íntegra
   * @param economicError rechazo seguro, si existe */
  record FinancialIdentity(UUID actorUserId, String fingerprint, String economicError) { }

  // Mención recibida: messageId es la clave de idempotencia (el id del mensaje
  // por HTTP, el request_id por evento); place dice por dónde llegó y dónde.
  record Mention(
      String messageId,
      UUID courseCohortId,
      String threadId,
      String senderRole,
      UUID actorUserId,
      String mentionText,
      Place place) {
    /** Sin lugar: llegó por HTTP desde chat. */
    public Mention {
      place = Objects.requireNonNullElse(place, Place.HTTP);
    }

    /** @param messageIdParam id del mensaje del chat (por HTTP, sin lugar)
     * @param course curso-cohorte
     * @param thread hilo del chat
     * @param role rol declarado por el emisor
     * @param actor identidad resuelta del actor, o {@code null}
     * @param text texto de la mención */
    public Mention(String messageIdParam, UUID course, String thread, String role, UUID actor, String text) {
      this(messageIdParam, course, thread, role, actor, text, Place.HTTP);
    }
  }

  /** @param source chat_http, chat_event o community_event (V179)
   * @param contextType tipo de lugar, o {@code null}
   * @param contextId canal o hilo, o {@code null}
   * @param triggerMessageId mensaje que mencionó, o {@code null} */
  record Place(String source, String contextType, String contextId, String triggerMessageId) {
    /** Por HTTP desde chat, sin lugar informado. */
    public static final Place HTTP = new Place("chat_http", null, null, null);
  }

  /** @param mention la mención recibida
   * @param outcome resultado ({@code answered}, {@code abstained}, ...)
   * @param replyText respuesta publicada; solo si fue respondida
   * @param citations fuentes de la respuesta publicada
   * @param requestId {@code X-Request-Id} de la llamada
   * @param traceparent contexto W3C de la llamada */
  record Entry(
      Mention mention,
      String outcome,
      String replyText,
      List<Citation> citations,
      String requestId,
      String traceparent) {
    /** Copia defensivamente las citas. */
    public Entry {
      citations = List.copyOf(Objects.requireNonNullElse(citations, List.of()));
    }
  }

  // Cita persistida en JSONB. Los dos últimos campos son aditivos: las filas
  // anteriores a este cambio se leen con null y el replay las conserva igual.
  record Citation(
      UUID documentId,
      String documentName,
      int pageNumber,
      Integer chunkIndex,
      String excerpt,
      String pageType,
      Double similarity) {

    /** Compatibilidad con citas persistidas antes de enriquecer el registro.
     * @param documentIdParam documento citado
     * @param documentNameParam nombre del documento
     * @param pageNumberParam página del documento
     * @param chunkIndexParam índice del fragmento en la página
     * @param excerptParam extracto citado, sin el ajuste del re-ranking */
    public Citation(
        UUID documentIdParam,
        String documentNameParam,
        int pageNumberParam,
        Integer chunkIndexParam,
        String excerptParam) {
      this(documentIdParam, documentNameParam, pageNumberParam, chunkIndexParam, excerptParam,
          null, null);
    }

    /** Compatibilidad mínima: documento, página y extracto.
     * @param documentNameParam nombre del documento citado
     * @param pageNumberParam página del documento
     * @param excerptParam extracto citado */
    public Citation(String documentNameParam, int pageNumberParam, String excerptParam) {
      this(null, documentNameParam, pageNumberParam, null, excerptParam, null, null);
    }
  }
}

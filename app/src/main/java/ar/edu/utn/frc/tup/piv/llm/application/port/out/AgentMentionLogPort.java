package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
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
      citations = List.copyOf(java.util.Objects.requireNonNullElse(citations, List.of()));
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

  /** @param messageId id del mensaje del chat (idempotencia)
   * @param courseCohortId curso-cohorte
   * @param threadId hilo del chat
   * @param senderRole rol declarado por el emisor
   * @param actorUserId identidad resuelta del actor, o {@code null}
   * @param mentionText texto de la mención */
  record Mention(
      String messageId,
      UUID courseCohortId,
      String threadId,
      String senderRole,
      UUID actorUserId,
      String mentionText) { }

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
      citations = List.copyOf(java.util.Objects.requireNonNullElse(citations, List.of()));
    }
  }

  /** @param documentName documento citado
   * @param pageNumber página
   * @param excerpt extracto citado */
  record Citation(String documentName, int pageNumber, String excerpt) { }
}

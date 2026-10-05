package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Registro de las menciones al @agente y su resultado (LLM-S18-H01, #4049). */
public interface AgentMentionLogPort {
  /** Guarda la mención; reintentar el mismo {@code messageId} no duplica.
   * @param entry mención y su resultado */
  void record(Entry entry);

  /** Borra un lote de menciones anteriores al corte.
   * @param cutoff instante límite (exclusivo)
   * @param batchSize máximo de filas a borrar
   * @return filas borradas */
  int purgeOlderThan(OffsetDateTime cutoff, int batchSize);

  /** Resultado ya guardado de una mención, para repetirlo (#6686).
   * @param messageId id del mensaje del chat
   * @return la fila registrada, o vacío si todavía no se procesó */
  Optional<Recorded> find(String messageId);

  /** Ejecuta {@code work} con un lock exclusivo por {@code messageId}, válido
   * entre réplicas: dos pedidos simultáneos del mismo mensaje se serializan.
   * @param messageId id del mensaje del chat
   * @param work trabajo a ejecutar con el lock tomado
   * @param <T> tipo del resultado
   * @return lo que devuelva {@code work} */
  <T> T withMessageLock(String messageId, Supplier<T> work);

  /** @param courseCohortId curso-cohorte con que se registró
   * @param outcome resultado registrado ({@code answered}, ...)
   * @param replyText respuesta publicada; solo si fue respondida
   * @param citations fuentes de la respuesta publicada */
  record Recorded(
      UUID courseCohortId, String outcome, String replyText, List<Citation> citations) {
    /** Copia defensivamente las citas. */
    public Recorded {
      citations = List.copyOf(java.util.Objects.requireNonNullElse(citations, List.of()));
    }
  }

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

package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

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

  /** Mención registrada.
   * @param messageId id del mensaje del chat (idempotencia)
   * @param courseCohortId curso-cohorte
   * @param threadId hilo del chat
   * @param senderRole rol declarado por el emisor
   * @param actorUserId identidad resuelta del actor, o {@code null}
   * @param outcome resultado ({@code answered}, {@code abstained}, ...)
   * @param mentionText texto de la mención
   * @param replyText respuesta publicada; solo si {@code outcome} es answered
   * @param citations fuentes de la respuesta publicada
   * @param requestId {@code X-Request-Id} de la llamada
   * @param traceparent contexto W3C de la llamada */
  record Entry(
      String messageId,
      UUID courseCohortId,
      String threadId,
      String senderRole,
      UUID actorUserId,
      String outcome,
      String mentionText,
      String replyText,
      List<Citation> citations,
      String requestId,
      String traceparent) {
    /** Copia defensivamente las citas. */
    public Entry {
      citations = citations == null ? List.of() : List.copyOf(citations);
    }
  }

  /** @param documentName documento citado
   * @param pageNumber página
   * @param excerpt extracto citado */
  record Citation(String documentName, int pageNumber, String excerpt) { }
}

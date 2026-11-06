package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Historial del chat 1 a 1 del agente con cada alumno, por curso (V212). */
public interface AgentChatPort {
  /** Rol de la pregunta del alumno. */
  String STUDENT = "student";
  /** Rol de la respuesta del agente. */
  String AGENT = "agent";

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param limit tope de mensajes
   * @return los últimos mensajes del alumno en el curso, del más viejo al
   *     más nuevo */
  List<Message> recent(UUID courseCohortId, UUID learnerId, int limit);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param requestKey Idempotency-Key del turno
   * @return el turno ya guardado con esa clave, si lo hay */
  Optional<Turn> turn(UUID courseCohortId, UUID learnerId, UUID requestKey);

  /** Guarda la pregunta y la respuesta juntas; si otro pedido ya guardó un
   * turno con la misma clave, devuelve ese y no guarda nada.
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @param turn turno a guardar
   * @return el turno guardado */
  Turn save(UUID courseCohortId, UUID learnerId, NewTurn turn);

  /** @param documentId documento citado
   * @param documentName nombre del documento
   * @param pageNumber página
   * @param excerpt extracto citado */
  record Citation(UUID documentId, String documentName, int pageNumber, String excerpt) { }

  /** @param id mensaje
   * @param role {@link #STUDENT} o {@link #AGENT}
   * @param content texto
   * @param kind de dónde sale la respuesta; {@code null} en una pregunta
   * @param citations fuentes de la respuesta
   * @param createdAt cuándo se escribió
   * @param requestKey turn identifier */
  record Message(UUID id, String role, String content, String kind, List<Citation> citations,
      OffsetDateTime createdAt, UUID requestKey) {
    /** Compatibility constructor for messages without a turn identifier.
     * @param idParam message id
     * @param roleParam message role
     * @param contentParam message content
     * @param kindParam reply kind
     * @param citationsParam citations
     * @param createdAtParam creation time */
    public Message(UUID idParam, String roleParam, String contentParam, String kindParam,
        List<Citation> citationsParam, OffsetDateTime createdAtParam) {
      this(idParam, roleParam, contentParam, kindParam, citationsParam, createdAtParam, null);
    }

    /** Copia defensiva de las citas. */
    public Message {
      citations = List.copyOf(Objects.requireNonNullElse(citations, List.of()));
    }
  }

  /** @param question pregunta del alumno
   * @param reply respuesta del agente */
  record Turn(Message question, Message reply) { }

  /** @param text texto del agente
   * @param kind de dónde sale la respuesta
   * @param citations fuentes de la respuesta
   * @param at cuándo respondió */
  record Answer(String text, String kind, List<Citation> citations, OffsetDateTime at) {
    /** Copia defensiva de las citas. */
    public Answer {
      citations = List.copyOf(Objects.requireNonNullElse(citations, List.of()));
    }
  }

  /** @param requestKey Idempotency-Key del turno
   * @param question texto del alumno
   * @param askedAt cuándo preguntó
   * @param answer respuesta del agente
   * @param requestId X-Request-Id del pedido
   * @param traceparent contexto W3C del pedido */
  record NewTurn(UUID requestKey, String question, OffsetDateTime askedAt, Answer answer, String requestId,
      String traceparent) {
    /** Exige la clave del turno. */
    public NewTurn {
      Objects.requireNonNull(requestKey, "requestKey es obligatoria");
    }
  }
}

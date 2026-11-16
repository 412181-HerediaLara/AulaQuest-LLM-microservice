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
   * @return los últimos mensajes del alumno en el curso (conversación por
   *     defecto), del más viejo al más nuevo */
  List<Message> recent(UUID courseCohortId, UUID learnerId, int limit);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param conversationId conversación del cuaderno, o {@code null} para la de por defecto
   * @param limit tope de mensajes
   * @return los últimos mensajes de esa conversación, del más viejo al más nuevo */
  List<Message> recent(UUID courseCohortId, UUID learnerId, UUID conversationId, int limit);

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
   * @param excerpt extracto citado
   * @param origin origen de la fuente: course u own */
  record Citation(UUID documentId, String documentName, int pageNumber, String excerpt, String origin) {
    /** @param documentIdParam documento citado
     * @param documentNameParam nombre del documento
     * @param pageNumberParam página
     * @param excerptParam extracto citado */
    public Citation(UUID documentIdParam, String documentNameParam, int pageNumberParam, String excerptParam) {
      this(documentIdParam, documentNameParam, pageNumberParam, excerptParam, "course");
    }
  }

  /** @param kind reply kind
   * @param citations supporting citations */
  record MessageDetails(String kind, List<Citation> citations) {
    /** Defensive copy. */
    public MessageDetails {
      citations = List.copyOf(Objects.requireNonNullElse(citations, List.of()));
    }
  }

  /** @param id message identifier
   * @param role message role
   * @param content message content
   * @param details reply details
   * @param createdAt creation time
   * @param requestKey turn identifier */
  record Message(UUID id, String role, String content, MessageDetails details,
      OffsetDateTime createdAt, UUID requestKey) {
    /** @return reply kind */
    public String kind() {
      return details.kind();
    }

    /** @return supporting citations */
    public List<Citation> citations() {
      return details.citations();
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
   * @param traceparent contexto W3C del pedido
   * @param conversationId conversación del cuaderno, o {@code null} para la de por defecto */
  record NewTurn(UUID requestKey, String question, OffsetDateTime askedAt, Answer answer, String requestId,
      String traceparent, UUID conversationId) {
    /** Exige la clave del turno. */
    public NewTurn {
      Objects.requireNonNull(requestKey, "requestKey es obligatoria");
    }

    /** Turno de la conversación por defecto.
     * @param requestKeyParam Idempotency-Key del turno
     * @param questionParam texto del alumno
     * @param askedAtParam cuándo preguntó
     * @param answerParam respuesta del agente
     * @param requestIdParam X-Request-Id del pedido
     * @param traceparentParam contexto W3C del pedido */
    public NewTurn(UUID requestKeyParam, String questionParam, OffsetDateTime askedAtParam, Answer answerParam,
        String requestIdParam, String traceparentParam) {
      this(requestKeyParam, questionParam, askedAtParam, answerParam, requestIdParam, traceparentParam, null);
    }
  }
}

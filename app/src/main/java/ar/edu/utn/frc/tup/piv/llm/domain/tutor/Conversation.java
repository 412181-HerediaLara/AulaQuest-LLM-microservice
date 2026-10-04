package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Conversación de tutoría asociada a un alumno y desafío.
 * @param identity identidad y pertenencia de la conversación
 * @param details título, estado y fecha de creación */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Conversation(
    @JsonUnwrapped Identity identity,
    @JsonUnwrapped Details details) {

  /** Valor de {@link #estado} mientras la conversación admite nuevos. */
  public static final String ESTADO_ABIERTA = "ABIERTA";
  /** Valor de {@link #estado} cuando la conversación ya no admite nuevos
   * mensajes. */
  public static final String ESTADO_CERRADA = "CERRADA";

  /** Identidad y pertenencia de una conversación.
   * @param id identificador
   * @param courseCohortId cohorte propietaria
   * @param learnerId alumno participante
   * @param challengeId desafío asociado */
  public record Identity(
      UUID id, UUID courseCohortId, UUID learnerId, UUID challengeId) { }

  /** Estado visible de una conversación.
   * @param titulo título visible
   * @param estado estado actual
   * @param createdAt instante de creación */
  public record Details(String titulo, String estado, OffsetDateTime createdAt) { }

  /** @return identificador de la conversación */
  public UUID id() {
    return identity.id();
  }

  /** @return cohorte propietaria */
  public UUID courseCohortId() {
    return identity.courseCohortId();
  }

  /** @return alumno participante */
  public UUID learnerId() {
    return identity.learnerId();
  }

  /** @return desafío asociado */
  public UUID challengeId() {
    return identity.challengeId();
  }

  /** @return título visible */
  public String titulo() {
    return details.titulo();
  }

  /** @return estado actual */
  public String estado() {
    return details.estado();
  }

  /** @return instante de creación */
  public OffsetDateTime createdAt() {
    return details.createdAt();
  }

  /** @param courseCohortId curso/cohorte propietario
   * @param learnerId alumno dueño de la conversación
   * @param challengeId desafío sobre el que trata la conversación
   * @param titulo título deseado, o {@code null}/vacío
   * @return una conversación nueva, abierta */
  public static Conversation nueva(
      UUID courseCohortId, UUID learnerId, UUID challengeId, String titulo) {
    String tituloEfectivo =
        (titulo == null || titulo.isBlank()) ? "Nueva conversación" : titulo.trim();
    return new Conversation(
        new Identity(UUID.randomUUID(), courseCohortId, learnerId, challengeId),
        new Details(tituloEfectivo, ESTADO_ABIERTA, OffsetDateTime.now()));
  }

  /** @return {@code true} si la conversación admite nuevos mensajes */
  @JsonIgnore
  public boolean isAbierta() {
    return ESTADO_ABIERTA.equalsIgnoreCase(estado());
  }

  /** Una conversación no se continúa desde otro desafío ni otro curso: se
   * mezclarían historiales. Un dato sin cargar en la conversación no restringe.
   * @param cohortId curso-cohorte del pedido
   * @param challenge desafío del pedido
   * @return {@code true} si el pedido es del mismo desafío y curso */
  public boolean esDelMismoDesafio(UUID cohortId, UUID challenge) {
    return (courseCohortId() == null || courseCohortId().equals(cohortId))
        && (challengeId() == null || challengeId().equals(challenge));
  }

  /** @return una copia de esta conversación con estado {@link #ESTADO_CERRADA} */
  public Conversation cerrar() {
    return new Conversation(
        identity, new Details(titulo(), ESTADO_CERRADA, createdAt()));
  }

  /** @param contenido texto del mensaje del alumno
   * @return un nuevo mensaje con rol {@link Message#ROL_ALUMNO}
   * @throws IllegalStateException si la conversación ya está cerrada */
  public Message crearMensajeAlumno(String contenido) {
    return crearMensajeAlumno(contenido, null, null);
  }

  /** @param contenido texto del mensaje del alumno
   * @param attemptId intento asociado
   * @param traceId traza asociada
   * @return un nuevo mensaje con rol {@link Message#ROL_ALUMNO}
   * @throws IllegalStateException si la conversación ya está cerrada */
  public Message crearMensajeAlumno(String contenido, UUID attemptId, String traceId) {
    if (!isAbierta()) {
      throw new IllegalStateException("No se pueden agregar mensajes a una conversación cerrada");
    }
    return Message.deAlumno(id(), contenido, attemptId, traceId);
  }

  /** @param contenido texto de la respuesta del tutor
   * @return un nuevo mensaje con rol {@link Message#ROL_TUTOR}
   * @throws IllegalStateException si la conversación ya está cerrada */
  public Message crearMensajeTutor(String contenido) {
    if (!isAbierta()) {
      throw new IllegalStateException("No se pueden agregar respuestas a una conversación cerrada");
    }
    return Message.de(id(), Message.ROL_TUTOR, contenido);
  }
}

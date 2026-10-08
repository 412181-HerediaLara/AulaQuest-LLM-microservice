package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Auditoría append-only de las transiciones de versión de material (#3986).
 * Se escribe en la misma transacción que la transición. */
public interface RagVersionAuditPort {
  /** @param transition transición a registrar */
  void record(Transition transition);

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @return las transiciones del material, de la más vieja a la más nueva */
  List<Recorded> findByMaterial(UUID courseCohortId, String contentId);

  /** @param userId usuario que pidió la transición, o {@code null} si fue el sistema
   * @param requestId {@code X-Request-Id} de la llamada, o {@code null}
   * @param traceparent contexto W3C de la llamada, o {@code null} */
  record Actor(UUID userId, String requestId, String traceparent) {
    /** @return el actor de las transiciones que hace el propio servicio */
    public static Actor system() {
      return new Actor(null, null, null);
    }
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId documento de la versión
   * @param contentId material en Tema 02, o {@code null} si es una subida directa
   * @param version número de versión */
  record VersionRef(UUID courseCohortId, UUID documentId, String contentId, int version) { }

  /** @param version versión que cambia de estado
   * @param from estado de origen, o {@code null} si la versión recién se crea
   * @param to estado de destino
   * @param actor quién la pidió
   * @param reason motivo legible */
  record Transition(
      VersionRef version,
      MaterialVersionState from,
      MaterialVersionState to,
      Actor actor,
      String reason) { }

  /** @param transition la transición registrada
   * @param recordedAt instante del registro */
  record Recorded(Transition transition, OffsetDateTime recordedAt) { }
}

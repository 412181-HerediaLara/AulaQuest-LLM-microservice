package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Cursos que el cambio del evaluador global deja fijados en el que venían
 * usando, y el aviso único que les ofrece pasarse al nuevo. */
public interface CourseEvaluatorNoticePort {

  /** Fija el anterior en los cursos que ya usan IA y lo seguían, y les avisa.
   * @param previous evaluador global que se reemplaza
   * @param next evaluador global nuevo
   * @param actorId quién lo cambió, o null si fue el sistema
   * @return cuántos cursos quedaron fijados */
  int pinAndNotify(UUID previous, UUID next, UUID actorId);

  /** @param courseId curso
   * @return su aviso sin responder, si tiene */
  Optional<Notice> pending(UUID courseId);

  /** @param noticeId aviso a cerrar
   * @param decision KEEP, SWITCH o EXPIRED
   * @param actorId quién responde, o null si lo cierra el sistema
   * @return false si ya estaba cerrado */
  boolean resolve(UUID noticeId, String decision, UUID actorId);

  /** @param id modelo desplegado
   * @param modelId modelo en el proveedor */
  record Model(UUID id, String modelId) { }

  /** @param id aviso
   * @param courseId curso
   * @param kept modelo con el que quedó fijado el curso
   * @param offered evaluador global nuevo
   * @param createdAt cuándo cambió el global */
  record Notice(UUID id, UUID courseId, Model kept, Model offered, Instant createdAt) { }
}

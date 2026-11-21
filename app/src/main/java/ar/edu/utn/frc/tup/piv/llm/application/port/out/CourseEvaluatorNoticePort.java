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

  /** Avisa a los cursos fijados en un candidato archivado y les ofrece el global
   * vigente; no avisa si es el mismo modelo o si el curso todavía calibra.
   * @param archived candidato archivado
   * @param actorId quién lo archivó, o null si fue el sistema
   * @return cuántos cursos recibieron el aviso */
  int notifyCoursesPinnedTo(UUID archived, UUID actorId);

  /** @param courseId curso
   * @return su aviso sin responder, si tiene */
  Optional<Notice> pending(UUID courseId);

  /** @param notice aviso leído, tal como se ofrecía
   * @param decision KEEP, SWITCH o EXPIRED
   * @param actorId quién responde, o null si lo cierra el sistema
   * @return false si ya estaba cerrado o la oferta cambió */
  boolean resolve(Notice notice, String decision, UUID actorId);

  /** @param id modelo desplegado
   * @param modelId modelo en el proveedor */
  record Model(UUID id, String modelId) { }

  /** @param id aviso
   * @param courseId curso
   * @param kept modelo con el que quedó fijado el curso
   * @param offered evaluador global nuevo
   * @param createdAt cuándo cambió el global
   * @param certifiedTeam con equipo certificado: no ofrece cambiar */
  record Notice(UUID id, UUID courseId, Model kept, Model offered, Instant createdAt,
      boolean certifiedTeam) {

    /** @return si el docente puede elegir cambiar al global */
    public boolean switchAllowed() {
      return !certifiedTeam;
    }
  }
}

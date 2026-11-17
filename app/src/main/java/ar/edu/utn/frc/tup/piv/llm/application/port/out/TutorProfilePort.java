package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import java.util.Optional;
import java.util.UUID;

/** Perfiles del profesor del cuaderno (V275). Cada alumno tiene, por curso,
 * un perfil predeterminado ({@code conversationId} nulo) y, si quiere, uno
 * por conversación. */
public interface TutorProfilePort {

  /** @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param conversationId conversación, o {@code null} para el predeterminado
   * @return el perfil guardado ahí, o vacío si no hay */
  Optional<TutorProfile> find(UUID courseCohortId, UUID learnerId, UUID conversationId);

  /** Guarda el perfil, reemplazando el que hubiera.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param conversationId conversación, o {@code null} para el predeterminado
   * @param profile perfil a guardar */
  void save(UUID courseCohortId, UUID learnerId, UUID conversationId, TutorProfile profile);

  /** @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param conversationId conversación, o {@code null} para el predeterminado
   * @return {@code false} si no había un perfil guardado ahí */
  boolean delete(UUID courseCohortId, UUID learnerId, UUID conversationId);
}

package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de repositorio de dominio para la raíz de agregado Conversation. */
public interface ConversationRepository {

  /** @param conversation conversación a persistir (nueva o existente)
   * @return la conversación persistida */
  Conversation save(Conversation conversation);

  /** @param id identificador de la conversación
   * @return la conversación, si existe */
  Optional<Conversation> findById(UUID id);

  /** @param learnerId alumno dueño de las conversaciones
   * @param courseCohortId curso/cohorte al que pertenecen
   * @return todas las conversaciones del alumno en ese curso/cohorte */
  default List<Conversation> find(UUID learnerId, UUID courseCohortId) {
    return find(learnerId, courseCohortId, null);
  }

  /** @param learnerId alumno dueño de las conversaciones
   * @param courseCohortId curso/cohorte al que pertenecen
   * @param challengeId desafío al que pertenecen
   * @return las conversaciones del alumno que cumplen el filtro */
  List<Conversation> find(UUID learnerId, UUID courseCohortId, UUID challengeId);
}

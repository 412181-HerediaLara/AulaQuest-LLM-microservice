package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Consulta la seguridad y vigencia de las skills para una reactivación (D-141). */
public interface SkillSafetyPort {

  /**
   * Determina si la versión de skill especificada es segura y está habilitada.
   *
   * @param skillVersionId identificador de la versión de skill
   * @return {@code true} si la skill está habilitada y segura; {@code false} si no
   */
  boolean isSkillSafe(UUID skillVersionId);
}

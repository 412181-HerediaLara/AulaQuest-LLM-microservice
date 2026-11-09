package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import java.util.Map;
import java.util.UUID;

/**
 * Lee la versión de política activa de cada organización en la base
 *     compartida (MOD-H10a).
 */
public interface ActivePolicyPort {

  /**
   * @return la versión activa de cada organización que activó una; las
   *     demás rigen con el yml
   */
  Map<UUID, PolicyVersion> activeByOrganization();
}

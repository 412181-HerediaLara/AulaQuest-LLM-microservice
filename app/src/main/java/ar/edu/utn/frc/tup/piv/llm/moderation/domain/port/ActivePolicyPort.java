package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import java.util.Optional;

/** Lee la versión de política activa de la base compartida (MOD-H10a). */
public interface ActivePolicyPort {

  /** @return la versión activa, o vacío si nunca se activó una (rige el yml) */
  Optional<PolicyVersion> active();
}

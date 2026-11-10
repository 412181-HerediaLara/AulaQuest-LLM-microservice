package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyActivation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import java.util.List;
import java.util.Optional;

/** Persistencia de las versiones de política y de sus activaciones
 * (MOD-H10a). Lo guardado no se modifica ni se borra. */
public interface ModerationPolicyPort extends ActivePolicyPort {

  /**
   * @return la versión activa de la organización del pedido, o vacío si
   *     nunca activó una
   */
  Optional<PolicyVersion> active();

  /** Toma el candado de escritura: dos admins a la vez no se pisan.
   * @return el número de la próxima versión */
  int lockForWrite();

  /** @return la versión que rige, o vacío si nunca se activó una (rige el yml) */
  Optional<Integer> activeVersion();

  /** @param record versión nueva */
  void save(PolicyRecord record);

  /** @param version número de versión
   * @return la versión guardada, si existe */
  Optional<PolicyRecord> find(int version);

  /** @return todas las versiones, de la más nueva a la más vieja */
  List<PolicyRecord> versions();

  /** @param change versión que pasa a regir
   * @param provenance ADMIN y motivos
   * @param idempotencyKey clave del pedido, o {@code null}
   * @return la activación registrada */
  PolicyActivation activate(
      PolicyActivation.Change change,
      PolicyActivation.Provenance provenance,
      String idempotencyKey);

  /** @param idempotencyKey clave del pedido
   * @return la activación que ya se hizo con esa clave, si hay */
  Optional<PolicyActivation> activationByKey(String idempotencyKey);

  /** @return el registro de activaciones, de la más nueva a la más vieja */
  List<PolicyActivation> activations();
}

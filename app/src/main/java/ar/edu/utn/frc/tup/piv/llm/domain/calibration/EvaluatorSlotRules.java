package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

/**
 * Reglas de dominio e invariantes para los slots de modelos evaluadores.
 * <p>
 * Define la cantidad mínima y máxima de slots permitidos para candidatos,
 * en estricta coherencia con la restricción de base de datos
 * {@code model_deployments_candidate_slot_check} introducida en Flyway V21.
 * </p>
 */
public final class EvaluatorSlotRules {

  /** Slot mínimo permitido para un modelo candidato. */
  public static final int MIN_CANDIDATE_SLOT = 1;

  /** Slot máximo permitido para un modelo candidato en competencia. */
  public static final int MAX_CANDIDATE_SLOT = 3;

  private EvaluatorSlotRules() {
    // Clase de utilidad no instanciable
  }
}

package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Respuesta de un proveedor con la severidad de la política (MOD-H11); solo
 * la crea {@link SeverityClassifier#assess}.
 * @param severity severidad según la política vigente
 * @param category categoría del proveedor, normalizada por su adapter
 * @param rawScore score crudo del proveedor, entre 0 y 1
 * @param provider id del proveedor que clasificó */
public record ProviderVerdict(
    ModerationSeverity severity, String category, double rawScore, String provider) {

  /** BAJA publica; MEDIA y ALTA bloquean (ModerationDecision.verdict).
   * @return true si la severidad es MEDIA o ALTA */
  public boolean blocks() {
    return severity != ModerationSeverity.BAJA;
  }
}

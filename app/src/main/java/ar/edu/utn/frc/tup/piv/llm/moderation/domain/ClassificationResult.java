package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Resultado común de un clasificador (EP-08): cada adapter traduce la salida
 * de su proveedor a este formato. El score se acota a 0.0..1.0.
 * @param score score del proveedor, entre 0 y 1
 * @param flagged si el proveedor marcó el candidato
 * @param category categoría o código de riesgo del proveedor
 * @param provider id del proveedor que clasificó */
public record ClassificationResult(
    double score, boolean flagged, String category, String provider) {

  /** Acota el score y normaliza nulos. */
  public ClassificationResult {
    score = Math.max(0.0, Math.min(1.0, score));
    if (category == null) {
      category = ModerationReasonCode.CLEAN;
    }
    if (provider == null) {
      provider = "";
    }
  }

  /** @param provider id del proveedor
   * @return resultado limpio (score 0, sin marcar) */
  public static ClassificationResult allow(String provider) {
    return new ClassificationResult(0.0, false, ModerationReasonCode.CLEAN, provider);
  }

  /** @param category categoría detectada
   * @param score score del proveedor
   * @param provider id del proveedor
   * @return resultado marcado */
  public static ClassificationResult block(String category, double score, String provider) {
    return new ClassificationResult(score, true, category, provider);
  }
}

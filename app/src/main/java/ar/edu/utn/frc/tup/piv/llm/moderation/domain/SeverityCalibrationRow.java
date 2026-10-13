package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Una fila de la tabla de calibración: qué pasa con un umbral MEDIA dado.
 * @param media umbral MEDIA probado (o el vigente, si decide por categoría)
 * @param blocked casos a bloquear que bloqueó
 * @param blocking casos que debían bloquearse
 * @param falsePositives casos BAJA que bloqueó */
public record SeverityCalibrationRow(double media, int blocked, int blocking, int falsePositives) {

  /** @return fracción de los casos a bloquear que bloqueó (1 si no había) */
  public double blockRate() {
    return blocking == 0 ? 1.0 : (double) blocked / blocking;
  }
}

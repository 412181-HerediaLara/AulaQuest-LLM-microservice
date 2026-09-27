package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Objects;

/** Value Object inmutable que modela el resultado de la evaluación de un
 * detector individual. Cumple con CA5 y CA_negativo_1 al no almacenar
 * expresiones regulares, palabras clave encontradas ni detalles de reglas
 * internas que pudieran filtrarse hacia el exterior. */
public final class DetectionResult {

  /** Si el detector aprobó (true) o rechazó (false) el mensaje evaluado. */
  private final boolean passed;
  /** Código de motivo del resultado (limpio o el motivo de rechazo). */
  private final String reasonCode;
  /** Nombre del detector que produjo este resultado. */
  private final String detectorName;
  /** Score de confianza del detector, acotado a [0.0, 1.0]. */
  private final double score;
  /** Latencia de la evaluación del detector, en milisegundos. */
  private final long latencyMs;

  /** @param passedParam si el detector aprobó el mensaje
   * @param reasonCodeParam código de motivo del resultado
   * @param detectorNameParam nombre del detector que produjo el resultado
   * @param scoreParam score de confianza, se acota a [0.0, 1.0]
   * @param latencyMsParam latencia de la evaluación, se acota a un mínimo */
  public DetectionResult(
      boolean passedParam, String reasonCodeParam, String detectorNameParam, double scoreParam, long latencyMsParam) {
    this.passed = passedParam;
    this.reasonCode = Objects.requireNonNull(reasonCodeParam, "reasonCode no puede ser nulo");
    this.detectorName = Objects.requireNonNull(detectorNameParam, "detectorName no puede ser nulo");
    this.score = Math.max(0.0, Math.min(1.0, scoreParam));
    this.latencyMs = Math.max(0, latencyMsParam);
  }

  /** @param detectorName nombre del detector que aprobó el mensaje
   * @param latencyMs latencia de la evaluación, en milisegundos
   * @return un resultado de aprobación limpio */
  public static DetectionResult pass(String detectorName, long latencyMs) {
    return new DetectionResult(true, ModerationReasonCode.CLEAN, detectorName, 0.0, latencyMs);
  }

  /** @param detectorName nombre del detector que rechazó el mensaje
   * @param reasonCode código de motivo del rechazo
   * @param score score de confianza del rechazo
   * @param latencyMs latencia de la evaluación, en milisegundos
   * @return un resultado de rechazo */
  public static DetectionResult fail(
      String detectorName, String reasonCode, double score, long latencyMs) {
    return new DetectionResult(false, reasonCode, detectorName, score, latencyMs);
  }

  /** @return {@code true} si el detector aprobó el mensaje */
  public boolean isPassed() {
    return passed;
  }

  /** @return {@code true} si el detector rechazó el mensaje */
  public boolean isFailed() {
    return !passed;
  }

  /** @return código de motivo del resultado */
  public String getReasonCode() {
    return reasonCode;
  }

  /** @return nombre del detector que produjo el resultado */
  public String getDetectorName() {
    return detectorName;
  }

  /** @return score de confianza del detector, en [0.0, 1.0] */
  public double getScore() {
    return score;
  }

  /** @return latencia de la evaluación, en milisegundos */
  public long getLatencyMs() {
    return latencyMs;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof DetectionResult that)) {
      return false;
    }
    return passed == that.passed
        && Double.compare(score, that.score) == 0
        && latencyMs == that.latencyMs
        && Objects.equals(reasonCode, that.reasonCode)
        && Objects.equals(detectorName, that.detectorName);
  }

  @Override
  public int hashCode() {
    return Objects.hash(passed, reasonCode, detectorName, score, latencyMs);
  }

  @Override
  public String toString() {
    return "DetectionResult{"
        + "passed="
        + passed
        + ", reasonCode='"
        + reasonCode
        + '\''
        + ", detectorName='"
        + detectorName
        + '\''
        + ", score="
        + score
        + ", latencyMs="
        + latencyMs
        + '}';
  }
}

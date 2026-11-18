package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

/** Topes de tokens de salida por función.
 * @param evaluator evaluador, con holgura para modelos que razonan
 * @param generator generador, que con 512 llegaba vacío
 * @param authoring AUTHORING: devuelve archivos completos
 * @param agent agente, cuando usa su función propia
 * @param practical corrector de prácticos: el razonamiento se descuenta de acá
 * @param copilot copiloto de calibración, por turno */
public record OutputTokenCaps(int evaluator, int generator, int authoring, int agent, int practical,
    int copilot) {

  /** Tope mínimo admitido para los topes configurables. */
  private static final int MIN_OUTPUT_TOKENS = 1;

  /** Exige que cada tope sea positivo. */
  public OutputTokenCaps {
    if (evaluator < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.evaluation.max-output-tokens debe ser positivo");
    }
    if (generator < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.generator.max-output-tokens debe ser positivo");
    }
    if (authoring < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.authoring.max-output-tokens must be positive");
    }
    if (agent < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.agent.max-output-tokens debe ser positivo");
    }
    if (practical < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.inference.practical.max-output-tokens must be positive");
    }
    if (copilot < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.calibration-copilot.max-output-tokens debe ser positivo");
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Internal execution envelope; never serialize, cache or log as a value DTO.
 * @param text generated response
 * @param inputTokens input token count
 * @param outputTokens output token count
 * @param providerFingerprint provider fingerprint
 * @param validation internal attempt refinement, never a public response field
 * @param finishReason motivo de fin informado por el proveedor (nombre del enum
 *     {@code ProviderReply.FinishReason}, p. ej. {@code LENGTH}), o {@code
 *     null} si el adaptador no lo conoce */
public record CalibrationProviderReply(
    String text, int inputTokens, int outputTokens, String providerFingerprint, Consumer<Boolean> validation,
    String finishReason) {
  /** Largo máximo del extracto de la respuesta cruda que se registra al
   * diagnosticar. */
  static final int MAX_EXCERPT_LENGTH = 500;

  /** Compatibility for callers without durable observation.
   * @param textParam response
   * @param inputParam input count
   * @param outputParam output count
   * @param fingerprintParam fingerprint */
  public CalibrationProviderReply(String textParam, int inputParam, int outputParam, String fingerprintParam) {
    this(textParam, inputParam, outputParam, fingerprintParam, null, null);
  }

  /** Compatibility for callers that observe the attempt but do not know the
   * finish reason.
   * @param textParam response
   * @param inputParam input count
   * @param outputParam output count
   * @param fingerprintParam fingerprint
   * @param validationParam internal attempt refinement */
  public CalibrationProviderReply(String textParam, int inputParam, int outputParam, String fingerprintParam,
      Consumer<Boolean> validationParam) {
    this(textParam, inputParam, outputParam, fingerprintParam, validationParam, null);
  }

  /** Runs the existing academic parser and refines the same physical attempt.
   * @param parser existing parser, without changing academic rules
   * @param <T> parsed scores
   * @return original parsed result */
  public <T> T parsed(Supplier<T> parser) {
    T result;
    try {
      result = parser.get();
    } catch (IllegalArgumentException invalid) {
      try {
        refine(false);
      } catch (RuntimeException persistence) {
        invalid.addSuppressed(persistence);
      }
      throw invalid;
    }
    refine(true);
    return result;
  }

  /** Diagnóstico de una respuesta que no se pudo usar: motivo de fin del
   * proveedor y un extracto de la respuesta cruda, truncado a {@link
   * #MAX_EXCERPT_LENGTH} caracteres. Nunca incluye el prompt ni credenciales:
   * solo lo que devolvió el modelo.
   * @return línea de diagnóstico para el log */
  public String diagnostic() {
    return "finish_reason=" + (finishReason == null ? "no informado" : finishReason)
        + ", extracto=\"" + excerpt(text) + "\"";
  }

  /** Extracto de una sola línea y acotado de la respuesta cruda.
   * @param raw respuesta cruda del modelo, puede ser nula
   * @return a lo sumo {@link #MAX_EXCERPT_LENGTH} caracteres, sin saltos de
   *     línea */
  static String excerpt(String raw) {
    if (raw == null) {
      return "";
    }
    String oneLine = raw.replace('\r', ' ').replace('\n', ' ');
    return oneLine.length() <= MAX_EXCERPT_LENGTH ? oneLine : oneLine.substring(0, MAX_EXCERPT_LENGTH);
  }

  private void refine(boolean valid) {
    if (validation != null) {
      validation.accept(valid);
    }
  }
}

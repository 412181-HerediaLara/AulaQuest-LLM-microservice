package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import com.fasterxml.jackson.databind.JsonNode;

/** Strict flag decoding, independent of transport and classifier configuration. */
final class SafeguardViolation {
  private SafeguardViolation() { }

  /** Solo 0, 1, true o false: otro valor no es un veredicto y no se interpreta
   * como "sin violación", que dejaría pasar el mensaje.
   * @param violation campo violation del JSON, o null si falta
   * @return true si el modelo marcó el candidato
   * @throws IllegalStateException si el valor no es 0, 1, true ni false */
  static boolean read(JsonNode violation) {
    if (violation != null && violation.isBoolean()) {
      return violation.asBoolean();
    }
    if (violation != null && violation.isIntegralNumber() && violation.canConvertToInt()) {
      int value = violation.asInt();
      if (value == 0 || value == 1) {
        return value == 1;
      }
    }
    throw new IllegalStateException(GroqSafeguardAdapter.PROVIDER + " returned an unrecognised verdict");
  }

}

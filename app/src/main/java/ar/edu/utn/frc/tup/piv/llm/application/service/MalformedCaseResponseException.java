package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.Map;

/** El modelo respondió un caso, pero no en el formato de evaluación requerido.
 * Conserva qué caso falló para explicárselo al docente sin exponer la respuesta
 * del modelo, que puede contener la solución esperada. */
final class MalformedCaseResponseException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;
  /** Largo máximo de {@code failure_detail} en la tabla de corridas. */
  private static final int MAX_DETAIL_LENGTH = 280;
  /** Causa para el resto de los códigos que no tienen una explicación propia. */
  private static final String GENERIC_REASON = "no respetó el formato de evaluación requerido";
  /** Explicación legible por código cerrado del parser estructurado. */
  private static final Map<String, String> REASONS =
      Map.of(
          "MODEL_RESPONSE_MALFORMED", "no devolvió un JSON válido",
          "MODEL_RESPONSE_TRUNCATED", "dejó la respuesta cortada",
          "MODEL_RESPONSE_EMBEDDED_JSON", "agregó texto fuera del JSON",
          "MODEL_RESPONSE_FIELD_MISSING", "omitió campos o dimensiones requeridos",
          "MODEL_RESPONSE_TYPE_INVALID",
              "usó un tipo de dato inválido o agregó campos no permitidos, como una justificación",
          "MODEL_RESPONSE_SCHEMA_MISMATCH", "usó otra versión del esquema",
          "MODEL_RESPONSE_PROFILE_MISMATCH", "devolvió un profileHash distinto al del prompt",
          "MODEL_RESPONSE_UNIT_UNKNOWN", "devolvió una dimensión que la rúbrica no tiene",
          "MODEL_RESPONSE_SCORE_OUT_OF_RANGE", "devolvió un puntaje fuera del rango 0 a 100",
          "MODEL_RESPONSE_SCORE_DUPLICATED", "repitió una dimensión");

  /** Número del caso que falló, desde 1. */
  private final int caseNumber;
  /** Total de casos de la corrida. */
  private final int totalCases;

  MalformedCaseResponseException(int caseNumberParam, int totalCasesParam, Throwable cause) {
    super("La respuesta del proveedor no tiene el formato de evaluación requerido", cause);
    this.caseNumber = caseNumberParam;
    this.totalCases = totalCasesParam;
  }

  /** @param modelId modelo evaluado, o {@code null} si no se conoce
   * @return detalle para el usuario: modelo, caso, causa y casos ya evaluados */
  String userDetail(String modelId) {
    String model = modelId == null || modelId.isBlank() ? "El modelo" : "El modelo " + modelId;
    String evaluated =
        caseNumber > 1
            ? " Los " + (caseNumber - 1) + " casos anteriores sí se evaluaron."
            : "";
    String detail =
        model + " respondió en el caso " + caseNumber + " de " + totalCases + ", pero "
            + reason() + "." + evaluated + " Reintentá o probá otro modelo.";
    return detail.length() <= MAX_DETAIL_LENGTH ? detail : detail.substring(0, MAX_DETAIL_LENGTH);
  }

  /** Busca en la cadena de causas el primer código cerrado del parser.
   * @return la explicación del primer código conocido, o una causa genérica */
  private String reason() {
    for (Throwable current = getCause(); current != null; current = current.getCause()) {
      String reason = current.getMessage() == null ? null : REASONS.get(current.getMessage());
      if (reason != null) {
        return reason;
      }
    }
    return GENERIC_REASON;
  }
}

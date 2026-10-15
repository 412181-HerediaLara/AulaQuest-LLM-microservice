package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MalformedCaseResponseExceptionTest {
  private static MalformedCaseResponseException failure(int caseNumber, String code) {
    var formatError = new IllegalArgumentException(
        "La respuesta del proveedor no tiene el formato de evaluación requerido",
        new IllegalArgumentException(code));
    return new MalformedCaseResponseException(caseNumber, 5, formatError);
  }

  @ParameterizedTest
  @CsvSource({
    "MODEL_RESPONSE_MALFORMED, no devolvió un JSON válido",
    "MODEL_RESPONSE_TRUNCATED, dejó la respuesta cortada",
    "MODEL_RESPONSE_EMBEDDED_JSON, agregó texto fuera del JSON",
    "MODEL_RESPONSE_FIELD_MISSING, omitió campos o dimensiones requeridos",
    "MODEL_RESPONSE_TYPE_INVALID, agregó campos no permitidos",
    "MODEL_RESPONSE_SCHEMA_MISMATCH, usó otra versión del esquema",
    "MODEL_RESPONSE_PROFILE_MISMATCH, profileHash distinto",
    "MODEL_RESPONSE_UNIT_UNKNOWN, dimensión que la rúbrica no tiene",
    "MODEL_RESPONSE_SCORE_OUT_OF_RANGE, fuera del rango 0 a 100",
    "MODEL_RESPONSE_SCORE_DUPLICATED, repitió una dimensión"
  })
  void explainsEachParserCode(String code, String expected) {
    assertThat(failure(2, code).userDetail("gpt-4o-mini")).contains(expected);
  }

  @Test
  void namesModelCaseAndPreviouslyEvaluatedCases() {
    String detail = failure(5, "MODEL_RESPONSE_TYPE_INVALID").userDetail("gpt-4o-mini");

    assertThat(detail)
        .startsWith("El modelo gpt-4o-mini respondió en el caso 5 de 5")
        .contains("Los 4 casos anteriores sí se evaluaron")
        .endsWith("Reintentá o probá otro modelo.");
  }

  @Test
  void omitsThePreviousCasesNoteOnTheFirstCase() {
    assertThat(failure(1, "MODEL_RESPONSE_MALFORMED").userDetail(null))
        .startsWith("El modelo respondió en el caso 1 de 5")
        .doesNotContain("anteriores");
  }

  @Test
  void blankModelIsTreatedAsUnknown() {
    assertThat(failure(1, "MODEL_RESPONSE_MALFORMED").userDetail("  "))
        .startsWith("El modelo respondió");
  }

  @Test
  void fallsBackToAGenericReasonForUnknownCodes() {
    assertThat(failure(3, "Faltan dimensiones estructuradas").userDetail("m"))
        .contains("no respetó el formato de evaluación requerido");
  }

  @Test
  void fallsBackWhenTheCauseHasNoMessage() {
    var error = new MalformedCaseResponseException(2, 5, new IllegalArgumentException((String) null));

    assertThat(error.userDetail("m")).contains("no respetó el formato de evaluación requerido");
  }

  @Test
  void neverExceedsTheColumnLength() {
    assertThat(failure(2, "MODEL_RESPONSE_TYPE_INVALID").userDetail("x".repeat(400)))
        .hasSize(280);
  }
}

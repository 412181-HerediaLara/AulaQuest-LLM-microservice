package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ResponseShapeTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String HASH = "a".repeat(64);

  @Test
  void describesAValidEnvelopeWithoutExposingValues() {
    String raw = "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + HASH + "\","
        + "\"scores\":[{\"unitId\":\"secreto\",\"score\":85},{\"unitId\":\"otro\",\"score\":70}]}";

    String shape = ResponseShape.describe(JSON, raw);

    assertThat(shape)
        .contains("claves=[schemaVersion, profileHash, scores]")
        .contains("profileHash=texto de 64 (esperado 64)")
        .contains("scores=2 ítems [{unitId:string,score:entero}]")
        .doesNotContain("secreto")
        .doesNotContain(HASH);
  }

  @Test
  void revealsDecimalScoresAndExtraFields() {
    String raw = "{\"profileHash\":\"" + HASH + "\",\"scores\":[{\"unitId\":\"a\",\"score\":7.5,"
        + "\"justificacion\":\"texto con la solucion\"}],\"notas\":\"x\"}";

    String shape = ResponseShape.describe(JSON, raw);

    assertThat(shape)
        .contains("notas")
        .contains("score:decimal")
        .contains("justificacion:string")
        .doesNotContain("la solucion");
  }

  @Test
  void flagsAShortProfileHashAndNonArrayScores() {
    assertThat(ResponseShape.describe(JSON, "{\"profileHash\":\"abc\",\"scores\":{}}"))
        .contains("texto de 3 (esperado 64)")
        .contains("scores=OBJECT");
    assertThat(ResponseShape.describe(JSON, "{\"profileHash\":12}"))
        .contains("profileHash=NUMBER")
        .contains("scores=ausente");
    assertThat(ResponseShape.describe(JSON, "{\"scores\":[1]}"))
        .contains("profileHash=ausente")
        .contains("scores=1 ítems [NUMBER]");
  }

  @Test
  void hidesKeysThatDoNotLookLikeIdentifiers() {
    String shape = ResponseShape.describe(JSON, "{\"Hola, esta es la solución\":1}");

    assertThat(shape).contains("claves=[?]").doesNotContain("solución");
  }

  @Test
  void describesNonJsonAndNonObjectResponses() {
    assertThat(ResponseShape.describe(JSON, "no es json")).contains("JSON no interpretable");
    assertThat(ResponseShape.describe(JSON, "```json\n{}\n```")).contains("JSON no interpretable");
    assertThat(ResponseShape.describe(JSON, "[1,2]")).contains("raíz=ARRAY");
    assertThat(ResponseShape.describe(JSON, "")).contains("raíz=vacía");
    assertThat(ResponseShape.describe(JSON, null)).contains("largo=0");
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Turno 9 de la sesión 38759aaf (curso ad38fc53), reproducido sin modelo. En
 * Enfoque, la rúbrica vigente del curso trae tres criterios y el borrador todavía
 * no los tiene. El docente dice «Conservar los tres» y el modelo manda de cada
 * uno solo la clave y el peso, como si ya existiera. El aplicador lo trata como
 * criterio nuevo y pide nombre y descripción: tres operaciones, tres errores
 * REQUIRED. Con los tres campos completos, en cambio, la propuesta se aplica.
 */
class CopilotFocusProposalTurnNineTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Set<String> NO_KEYS = Set.of();

  private static final String KEY_AND_WEIGHT_ONLY = "["
      + "{\"op\":\"upsert_dimension\",\"key\":\"que_hace\",\"weight\":33.3},"
      + "{\"op\":\"upsert_dimension\",\"key\":\"problema\",\"weight\":33.3},"
      + "{\"op\":\"upsert_dimension\",\"key\":\"plan_solucion\",\"weight\":33.3}]";

  private static final String WITH_NULL_DESCRIPTION = "["
      + "{\"op\":\"upsert_dimension\",\"key\":\"que_hace\",\"name\":\"Qué está haciendo\",\"weight\":33.3,\"description\":null},"
      + "{\"op\":\"upsert_dimension\",\"key\":\"problema\",\"name\":\"Problema concreto\",\"weight\":33.3,\"description\":null},"
      + "{\"op\":\"upsert_dimension\",\"key\":\"plan_solucion\",\"name\":\"Planificación de la solución\",\"weight\":33.3,\"description\":null}]";

  private static final String WITH_ALL_FIELDS = "["
      + "{\"op\":\"upsert_dimension\",\"key\":\"que_hace\",\"name\":\"Qué está haciendo\",\"weight\":33.3,"
      + "\"description\":\"Bien: explica qué intenta lograr. Mal: no da contexto.\"},"
      + "{\"op\":\"upsert_dimension\",\"key\":\"problema\",\"name\":\"Problema concreto\",\"weight\":33.3,"
      + "\"description\":\"Bien: distingue lo esperado de lo obtenido. Mal: no precisa qué ocurrió.\"},"
      + "{\"op\":\"upsert_dimension\",\"key\":\"plan_solucion\",\"name\":\"Planificación de la solución\","
      + "\"weight\":33.3,\"description\":\"Bien: propone próximos pasos. Mal: pide la solución completa.\"}]";

  private static JsonNode courseDraftWithoutCriteria() {
    return MAPPER.createObjectNode().put("schema_version", 2).put("kind", "COURSE");
  }

  private static CopilotPatchApplier.Turn copilotTurn() {
    return new CopilotPatchApplier.Turn(CopilotPatchAuthor.COPILOT, null, 1);
  }

  private static CopilotPatchApplier.Result applyJson(String patch) throws Exception {
    var parsed = CopilotPatchParser.parse(MAPPER.readTree(patch), NO_KEYS);
    assertThat(parsed.violations()).isEmpty();
    return CopilotPatchApplier.apply(courseDraftWithoutCriteria(), CopilotDraftMeta.empty(), parsed.ops(),
        copilotTurn());
  }

  @Test
  void conservarLosTresConSoloClaveYPesoDaTresErroresRequired() throws Exception {
    var result = applyJson(KEY_AND_WEIGHT_ONLY);

    assertThat(result.valid()).isFalse();
    assertThat(result.violations()).hasSize(3);
    assertThat(result.violations()).allSatisfy(v -> assertThat(v.code()).isEqualTo(CopilotPatchViolation.REQUIRED));
    assertThat(result.violations()).extracting(CopilotPatchViolation::path)
        .containsExactly("/patch/0/op", "/patch/1/op", "/patch/2/op");
  }

  @Test
  void conservarLosTresConDescripcionNulaDaTresErroresRequired() throws Exception {
    var result = applyJson(WITH_NULL_DESCRIPTION);

    assertThat(result.valid()).isFalse();
    assertThat(result.violations()).hasSize(3);
    assertThat(result.violations()).allSatisfy(v -> assertThat(v.code()).isEqualTo(CopilotPatchViolation.REQUIRED));
    assertThat(result.violations()).extracting(CopilotPatchViolation::path)
        .containsExactly("/patch/0/op", "/patch/1/op", "/patch/2/op");
  }

  @Test
  void losTresCriteriosCompletosDeLaRubricaSeProponenSinErrores() throws Exception {
    var result = applyJson(WITH_ALL_FIELDS);

    assertThat(result.valid()).isTrue();
    assertThat(result.bundleDraft().path("dimensions")).hasSize(3);
  }
}

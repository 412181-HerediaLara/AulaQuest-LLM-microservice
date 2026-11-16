package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lectura del borrador: claves, casos, textos del desafío y copias con casos nuevos. */
class CopilotBundleViewTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void leeLasClavesEnOrdenYTolerasBorradorNuloOSinDimensiones() {
    ObjectNode bundle = mapper.createObjectNode();
    bundle.putArray("dimensions").addObject().put("key", "a");
    bundle.withArray("dimensions").addObject().put("key", "b");

    assertThat(CopilotBundleView.keysOf(bundle)).containsExactly("a", "b");
    assertThat(CopilotBundleView.keysOf(null)).isEmpty();
    assertThat(CopilotBundleView.keysOf(mapper.createObjectNode())).isEmpty();
    assertThat(CopilotBundleView.keysOf(mapper.createObjectNode().put("dimensions", "no"))).isEmpty();
  }

  @Test
  void losCasosFaltantesOMalFormadosSonUnArregloVacio() {
    assertThat(CopilotBundleView.goldenCasesOf(null)).isEmpty();
    assertThat(CopilotBundleView.goldenCasesOf(mapper.createObjectNode())).isEmpty();
    assertThat(CopilotBundleView.goldenCasesOf(mapper.createObjectNode().put("golden_cases", "x"))).isEmpty();
  }

  @Test
  void elEnunciadoSoloExisteSiLaSesionEsDeUnDesafio() {
    ObjectNode bundle = mapper.createObjectNode();
    bundle.putObject("context").put("statement", "Resolvé X");
    CopilotSession withChallenge = session(UUID.randomUUID(), bundle);
    CopilotSession courseOnly = session(null, bundle);

    assertThat(CopilotBundleView.statementOf(withChallenge)).isEqualTo("Resolvé X");
    assertThat(CopilotBundleView.statementOf(courseOnly)).isNull();
  }

  @Test
  void elPromptDelDocenteEsNuloSiFalta() {
    assertThat(CopilotBundleView.teacherPromptOf(mapper.createObjectNode().put("teacher_prompt", "hola")))
        .isEqualTo("hola");
    assertThat(CopilotBundleView.teacherPromptOf(mapper.createObjectNode())).isNull();
  }

  @Test
  void agregarCasosCopiaElBorradorSinTocarElOriginal() {
    ObjectNode bundle = mapper.createObjectNode();
    bundle.putArray("golden_cases").addObject().put("n", 1);
    JsonNode extra = mapper.createObjectNode().put("n", 2);

    JsonNode copy = CopilotBundleView.withCases(bundle, List.of(extra));

    assertThat(copy.path("golden_cases")).hasSize(2);
    assertThat(bundle.path("golden_cases")).hasSize(1);
  }

  @Test
  void elBorradorSigueIgualConLasMismasClavesYLaMismaCantidadDeCasos() {
    ObjectNode before = mapper.createObjectNode();
    before.putArray("dimensions").addObject().put("key", "a");
    ObjectNode same = before.deepCopy();
    ObjectNode otherKey = before.deepCopy();
    ((ObjectNode) otherKey.path("dimensions").get(0)).put("key", "z");
    ObjectNode moreCases = before.deepCopy();
    moreCases.putArray("golden_cases").addObject();

    assertThat(CopilotBundleView.sameDraft(before, same)).isTrue();
    assertThat(CopilotBundleView.sameDraft(before, otherKey)).isFalse();
    assertThat(CopilotBundleView.sameDraft(before, moreCases)).isFalse();
  }

  @Test
  void soloElErrorDeCantidadDeCasosNoCuentaComoContenidoInvalido() {
    assertThat(CopilotBundleView.contentIsValid(mapper.createObjectNode())).isFalse();
  }

  private static CopilotSession session(UUID challenge, JsonNode bundle) {
    Instant now = Instant.parse("2026-11-16T12:00:00Z");
    return new CopilotSession(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), challenge, UUID.randomUUID(),
        CopilotStage.CASES, bundle, new ObjectMapper().createObjectNode(), 1, 0, now, now, now.plusSeconds(60));
  }
}

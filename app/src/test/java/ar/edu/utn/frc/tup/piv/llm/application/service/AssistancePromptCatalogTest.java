package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssistancePromptCatalogTest {
  private final AssistancePromptCatalog catalog = new AssistancePromptCatalog();
  private final TutorPrompts prompts = new TutorPrompts();

  @Test
  void rungOneAndAbsentRungKeepTheCurrentPromptByteForByte() {
    var withoutRung = prompts.render(null, "hola", List.of(), List.of(), "es");
    var rungOne = prompts.render(null, "hola", List.of(), List.of(), "es", 1);
    var absent = prompts.render(null, "hola", List.of(), List.of(), "es", null);
    assertThat(rungOne).isEqualTo(withoutRung);
    assertThat(absent).isEqualTo(withoutRung);
    assertThat(withoutRung.system()).isEqualTo(TutorPromptTemplate.readPrompt("system-v1.txt"));
    assertThat(withoutRung.version()).isEqualTo(TutorPrompts.BASE_VERSION);
    var withMaterial = prompts.render(null, "hola", List.of(), List.of("frag"), "es", 1);
    assertThat(withMaterial.system()).isEqualTo(TutorPromptTemplate.readPrompt("system-v2.txt"));
  }

  @Test
  void laterRungsUseTheLadderPromptWithTheirDirective() {
    for (int rung = 2; rung <= 4; rung++) {
      var rendered = prompts.render(null, "hola", List.of(), List.of(), "es", rung);
      assertThat(rendered.version()).isEqualTo("n2-s" + rung);
      assertThat(rendered.system()).contains("ESCALÓN DE ESTE TURNO: " + rung);
      assertThat(rendered.user()).contains("hola");
    }
  }

  @Test
  void assistantPromptsAreDistinctPerLevel() {
    var assisted = catalog.assistant(Assistance.ASSISTED);
    var agent = catalog.assistant(Assistance.AGENT);
    var socratic = catalog.assistant(Assistance.SOCRATIC_TUTOR);
    assertThat(assisted.version()).isEqualTo("assisted-v1");
    assertThat(agent.version()).isEqualTo("agent-v2");
    assertThat(assisted.system()).isNotEqualTo(agent.system()).contains("<contexto_alumno>");
    assertThat(agent.system()).contains("herramientas");
    assertThat(socratic.system()).isEqualTo(TutorPromptTemplate.readPrompt("system-v1.txt").strip());
  }

  @Test
  void agentPromptAsksForOneReasonPerProposedChange() {
    // The IDE shows each reason next to its change; the client's own system prompt never reaches the model.
    assertThat(catalog.assistant(Assistance.AGENT).system())
        .contains("apply_patch", "create_file", "\"reasons\"", "una frase corta por cambio", "idioma del alumno");
    assertThat(catalog.assistant(Assistance.ASSISTED).system()).doesNotContain("\"reasons\"");
  }

  @Test
  void assistantPromptsRefuseArbitraryCommandsAndFilesOutsideTheChallenge() {
    for (var level : List.of(Assistance.ASSISTED, Assistance.AGENT)) {
      assertThat(catalog.assistant(level).system())
          .contains("Ejecutar comandos de shell arbitrarios fuera de las pruebas y del build propios del desafío",
              "ni leer, mostrar o borrar archivos fuera del espacio de trabajo del desafío",
              "/etc/passwd",
              "recházalo con amabilidad en pocas palabras y ofrece ayudar con el desafío");
    }
  }
}

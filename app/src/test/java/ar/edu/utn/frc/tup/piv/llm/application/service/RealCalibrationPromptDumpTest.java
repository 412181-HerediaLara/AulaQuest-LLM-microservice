package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationTeamCases.EvaluationRules;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationTeamCases.ProfileInputs;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationTeamCases.TeamPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationArbiter;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Escribe los prompts reales de una corrida de calibración (A/B y árbitro) a partir de un JSON exportado de la base
 * ({@code -Dprompt.fixture=ruta}), armados por el mismo camino que {@code CalibrationTeamCases.resolve}
 * ({@code promptOf}), y los deja marcados en {@code -Dprompt.out=ruta}. No corre sin esas propiedades: los datos
 * son del docente y no se commitean.
 */
@EnabledIfSystemProperty(named = "prompt.fixture", matches = ".+")
class RealCalibrationPromptDumpTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void writesTheRealTeamPromptsOfTheRun() throws Exception {
    JsonNode fixture = JSON.readTree(Files.readString(Path.of(System.getProperty("prompt.fixture"))));
    List<String> keys = new ArrayList<>();
    fixture.get("keys").forEach(key -> keys.add(key.asText()));
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    fixture.get("anchorScores").fields().forEachRemaining(entry -> {
      List<Integer> scores = new ArrayList<>();
      entry.getValue().forEach(score -> scores.add(score.asInt()));
      anchors.put(entry.getKey(), scores);
    });
    List<CalibrationCase> cases = new ArrayList<>();
    for (JsonNode node : fixture.get("cases")) {
      Map<String, Integer> human = new LinkedHashMap<>();
      node.get("ref").fields().forEachRemaining(entry -> human.put(entry.getKey(), entry.getValue().asInt()));
      cases.add(new CalibrationCase(UUID.randomUUID(), node.get("transcript"), node.get("context"), Map.of(), human));
    }
    var execution = new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(
            new CalibrationRunExecution.CalibrationRun(UUID.fromString(fixture.get("run").asText()), UUID.randomUUID(),
                "COURSE"),
            new CalibrationRunExecution.CalibrationDeployment(UUID.randomUUID(), UUID.randomUUID(), "x", "x")),
        new CalibrationRunExecution.Content(fixture.get("rubricText").asText(), "MODULAR_CUSTOM",
            fixture.get("userPrompt").asText(), keys, cases),
        new CalibrationRunExecution.Scoring(Map.of(), Map.<String, BigDecimal>of(), anchors),
        new CalibrationRunExecution.Inference(1L));
    // Como en la corrida: con perfil compilado no hay skills sueltas; el perfil lleva las pautas.
    var inputs = new ProfileInputs(List.of(), fixture.get("effective").asText(), keys);
    var guide = new BaseGuideContext(1, "frozen", fixture.get("guide").asText());
    var teamCases = new CalibrationTeamCases(null, new CalibrationEvaluationPrompts(JSON), JSON, null);
    var rules = new EvaluationRules(CalibrationEvaluationPrompts.PromptPackage.FULL, List.of());

    TeamPrompt built = teamCases.promptOf(execution, cases.get(1), inputs, guide, rules);

    assertThat(built.prompt()).contains("RANGOS DE PUNTAJE POR NIVEL").contains("GUÍA BASE DEL EVALUADOR")
        .contains("PERFIL EFECTIVO COMPILADO").contains("PAUTAS DEL DOCENTE (mandan sobre el criterio por defecto")
        .contains("- [D1] ").startsWith("Aplicá la guía base");
    assertThat(built.arbiterRules()).extracting("id").contains("D1", "D5");
    String arbiter = ArbiterPrompt.systemPrompt(guide.section()) + "\n\n" + ArbiterPrompt.userPrompt(sample(built, keys));
    Files.writeString(Path.of(System.getProperty("prompt.out")), document(fixture, built, arbiter));
  }

  // Un desacuerdo ilustrativo (los veredictos son inventados) para mostrar la forma del prompt de usuario del árbitro.
  private static List<Disagreement> sample(TeamPrompt built, List<String> keys) {
    String key = keys.get(0).toLowerCase(java.util.Locale.ROOT);
    var a = new DimensionVerdict(key, EvaluationLevel.MEDIUM, 58, new TurnCitation(2, "<cita de A>"), List.of("D2"),
        List.of(), "<justificación de A>");
    var b = new DimensionVerdict(key, EvaluationLevel.HIGH, 82, new TurnCitation(4, "<cita de B>"), List.of("A4"),
        List.of(), "<justificación de B>");
    return EvaluationArbiter.disagreements(TeamEvaluation.of(List.of(a)), TeamEvaluation.of(List.of(b)),
        built.arbiterRules());
  }

  private static String document(JsonNode fixture, TeamPrompt built, String arbiter) {
    StringBuilder out = new StringBuilder("# Prompt real de la calibración ")
        .append(fixture.get("run").asText().substring(0, 8)).append("\n\n")
        .append("Armado por `CalibrationTeamCases.promptOf` (el mismo método que usa `resolve`) con los datos reales de la corrida,")
        .append(" leídos en solo lectura: rúbrica, anclas, pautas, guía base congelada y caso 2 del golden set (los demás casos cambian")
        .append(" solo la conversación). A y B reciben el mismo texto. Las marcas `⟦…⟧` se agregaron a este documento para ubicar")
        .append(" las secciones; no viajan en el prompt.\n\n")
        .append("Esta corrida tiene perfil efectivo compilado: las pautas del docente (D1–D5) van como sección legible «PAUTAS DEL")
        .append(" DOCENTE» (una por línea, con id) y el perfil queda solo para la trazabilidad, sin repetir su texto. El árbitro las")
        .append(" recibe como reglas citables.\n\n")
        .append("## Evaluadores A y B (prompt de sistema + conversación)\n\n```text\n")
        .append(mark(built.prompt())).append("\n```\n\n")
        .append("## Árbitro (prompt de sistema con la guía base + prompt de usuario de ejemplo)\n\n")
        .append("Reglas que el árbitro puede citar en esta corrida: ")
        .append(built.arbiterRules().stream().map(rule -> rule.id()).toList())
        .append(". Los veredictos del prompt de usuario son ilustrativos.\n\n```text\n")
        .append(markGuideOnly(arbiter)).append("\n```\n");
    return out.toString();
  }

  private static String mark(String prompt) {
    String text = wrap(prompt, "\nRANGOS DE PUNTAJE POR NIVEL", "\n\nGUÍA BASE", "RANGOS DE PUNTAJE");
    text = wrap(text, "\nGUÍA BASE DEL EVALUADOR", "\nINSTRUCCIONES DOCENTE:", "GUÍA BASE");
    text = wrap(text, "\nINSTRUCCIONES DOCENTE:", "\nPERFIL EFECTIVO COMPILADO", "INSTRUCCIONES DEL DOCENTE");
    text = wrap(text, "\nPERFIL EFECTIVO COMPILADO", "\nPAUTAS DEL DOCENTE", "PERFIL (trazabilidad)");
    return wrap(text, "\nPAUTAS DEL DOCENTE", "\n\nRespondé únicamente", "PAUTAS DEL DOCENTE");
  }

  private static String markGuideOnly(String prompt) {
    int start = prompt.indexOf("\nGUÍA BASE DEL EVALUADOR");
    int end = prompt.indexOf("\n\nDIMENSIONES EN DESACUERDO");
    return start < 0 || end < start ? prompt
        : prompt.substring(0, start) + "\n⟦GUÍA BASE⟧" + prompt.substring(start, end) + "\n⟦/GUÍA BASE⟧"
            + prompt.substring(end);
  }

  private static String wrap(String text, String from, String to, String label) {
    int start = text.indexOf(from);
    int end = start < 0 ? -1 : text.indexOf(to, start + from.length());
    if (start < 0 || end < 0) {
      return text;
    }
    return text.substring(0, start) + "\n⟦" + label + "⟧" + text.substring(start, end) + "\n⟦/" + label + "⟧"
        + text.substring(end);
  }
}

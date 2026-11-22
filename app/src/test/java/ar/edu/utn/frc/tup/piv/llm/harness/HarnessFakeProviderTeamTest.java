package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationTeamParser;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * El proveedor falso con equipo responde A, B y el árbitro en los formatos que parsea el servicio, y el guion de
 * B y del árbitro sale de los porcentajes pedidos y es el mismo en cada corrida.
 */
class HarnessFakeProviderTeamTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final HarnessSettings.FakeBehavior CLEAN = new HarnessSettings.FakeBehavior(0, 0, 0, 0);
  private static final String SNIPPET = "Hola, necesito ayuda con la recursión";
  private static final Map<String, Integer> TRUTH = Map.of("autonomia", 20, "claridad", 60, "precision", 90);
  private static final List<String> KEYS = List.of("autonomia", "claridad", "precision");
  private static final String TEAM_PROMPT = "Eres un evaluador que puntúa una transcripción.\n"
      + "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[]}\n" + SNIPPET;

  @Test
  void aBYElArbitroRespondenEnSusFormatosYSeCuentanPorRol() throws Exception {
    var team = new HarnessSettings.Team(true, "modelo-b", "modelo-arbitro", 100, 0);
    try (var fake = new HarnessFakeProvider(1L, CLEAN, team)) {
      fake.register(SNIPPET, TRUTH);

      TeamEvaluation a = parse(ask(fake, "modelo-a", TEAM_PROMPT));
      TeamEvaluation b = parse(ask(fake, "modelo-b", TEAM_PROMPT));
      var disagreements = disagreementsOf(a, b);
      String arbiterReply = ask(fake, "modelo-arbitro",
          ArbiterPrompt.systemPrompt() + "\n\n" + ArbiterPrompt.userPrompt(disagreements));
      Map<String, ArbiterDecision> decisions = ArbiterPrompt.parse(arbiterReply);

      assertThat(a.verdicts().get("autonomia").level()).isEqualTo(EvaluationLevel.LOW);
      // Con teamDisagree=100 B lee otro nivel que A en todas las dimensiones.
      assertThat(disagreements).hasSize(3);
      assertThat(decisions.keySet()).containsExactlyInAnyOrderElementsOf(KEYS);
      assertThat(decisions.values()).allMatch(decision -> decision instanceof ArbiterDecision.Chosen);
      assertThat(fake.requestsByRole()).containsEntry(HarnessFakeProvider.Role.EVALUATOR_A, 1)
          .containsEntry(HarnessFakeProvider.Role.EVALUATOR_B, 1)
          .containsEntry(HarnessFakeProvider.Role.ARBITER, 1);
    }
  }

  @Test
  void sinDesacuerdoBLeeLosMismosNivelesQueA() throws Exception {
    var team = new HarnessSettings.Team(true, "modelo-b", "modelo-arbitro", 0, 0);
    try (var fake = new HarnessFakeProvider(1L, CLEAN, team)) {
      fake.register(SNIPPET, TRUTH);

      TeamEvaluation a = parse(ask(fake, "modelo-a", TEAM_PROMPT));
      TeamEvaluation b = parse(ask(fake, "modelo-b", TEAM_PROMPT));

      assertThat(disagreementsOf(a, b)).isEmpty();
    }
  }

  @Test
  void conTeamDoubtAlCienElArbitroDeclaraDudaEnTodasLasDimensiones() throws Exception {
    var team = new HarnessSettings.Team(true, "modelo-b", "modelo-arbitro", 100, 100);
    try (var fake = new HarnessFakeProvider(1L, CLEAN, team)) {
      fake.register(SNIPPET, TRUTH);
      TeamEvaluation a = parse(ask(fake, "modelo-a", TEAM_PROMPT));
      TeamEvaluation b = parse(ask(fake, "modelo-b", TEAM_PROMPT));

      String reply = ask(fake, "modelo-arbitro",
          ArbiterPrompt.systemPrompt() + "\n\n" + ArbiterPrompt.userPrompt(disagreementsOf(a, b)));

      assertThat(ArbiterPrompt.parse(reply).values()).hasSize(3)
          .allMatch(decision -> decision instanceof ArbiterDecision.Doubt);
    }
  }

  @Test
  void elGuionEsElMismoEnCadaCorrida() throws Exception {
    var team = new HarnessSettings.Team(true, "modelo-b", "modelo-arbitro", 50, 0);
    String first;
    String second;
    try (var fake = new HarnessFakeProvider(1L, CLEAN, team)) {
      fake.register(SNIPPET, TRUTH);
      first = ask(fake, "modelo-b", TEAM_PROMPT);
    }
    try (var fake = new HarnessFakeProvider(99L, CLEAN, team)) {
      fake.register(SNIPPET, TRUTH);
      second = ask(fake, "modelo-b", TEAM_PROMPT);
    }

    assertThat(second).isEqualTo(first);
  }

  @Test
  void sinEquipoTodoPedidoEsDeAYSeguisSiendoElSobreDeSiempre() throws Exception {
    try (var fake = new HarnessFakeProvider(1L, CLEAN)) {
      fake.register(SNIPPET, TRUTH);

      String reply = ask(fake, "cualquiera", "profileHash " + "a".repeat(64) + "\n" + SNIPPET);

      assertThat(JSON.readTree(reply).path("schemaVersion").asText()).isEqualTo("1.0");
      assertThat(fake.requestsByRole()).containsOnlyKeys(HarnessFakeProvider.Role.EVALUATOR_A);
    }
  }

  @Test
  void laSkillDelArbitroNoEntraEnLaCuentaDeLaVariante() throws Exception {
    var team = new HarnessSettings.Team(true, "modelo-b", "modelo-arbitro", 100, 0);
    try (var fake = new HarnessFakeProvider(1L, CLEAN, team)) {
      fake.register(SNIPPET, TRUTH);
      int mark = fake.finishReasonMark();
      ask(fake, "modelo-a", HarnessFakeProvider.SKILL_TOKEN + "\n" + TEAM_PROMPT);
      ask(fake, "modelo-arbitro", "## x\nEvaluador A: nivel low\n- [rubrica] regla");

      assertThat(fake.skillPromptsSince(mark)).containsExactly(1, 1);
    }
  }

  private static TeamEvaluation parse(String reply) {
    return EvaluationTeamParser.parse(reply, KEYS, 4);
  }

  private static List<Disagreement> disagreementsOf(TeamEvaluation a, TeamEvaluation b) {
    var rule = new ArbiterRule("rubrica", null, "Las anclas de la rúbrica");
    return ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationArbiter.disagreements(a, b, List.of(rule));
  }

  private static String ask(HarnessFakeProvider fake, String model, String prompt) throws Exception {
    String body = JSON.writeValueAsString(Map.of("model", model,
        "messages", List.of(Map.of("role", "user", "content", prompt))));
    HttpResponse<String> response = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI.create(fake.baseUrl() + "/chat/completions"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
        HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    return JSON.readTree(response.body()).path("choices").path(0).path("message").path("content").asText();
  }
}

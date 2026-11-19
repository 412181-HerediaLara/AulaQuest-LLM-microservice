package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import ar.edu.utn.frc.tup.piv.llm.harness.K7Result.CaseDetail;
import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Dim;
import ar.edu.utn.frc.tup.piv.llm.it.AbstractIntegrationIT;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * K7: el copiloto de calibración recorrido de punta a punta por HTTP (MockMvc con la seguridad real, Postgres de
 * Testcontainers y la aplicación real) con un docente guionado, tres cursos de temas distintos y un desafío del
 * primero que se calibre. Cada recorrido va de la sesión a la entrega por B3, lanza la calibración del borrador y
 * verifica la activación.
 *
 * <p>Solo corre con {@code -Dk7=true} y su nombre termina en {@code IT}, pero {@code @EnabledIfSystemProperty} lo
 * desactiva en {@code mvn verify}. Con {@code -Dk7.provider=real} gasta cuota de OpenCode Go, con el tope duro
 * {@code -Dk7.maxCalls}: todo pedido al proveedor pasa por {@link K7CountingProxy}, que lo cuenta (reintentos por 429
 * incluidos) y no reenvía el que pasa el tope. Antes de cada recorrido se reserva su peor caso ({@link K7Budget}).
 * Ver {@code docs/06-operacion-calidad-y-pruebas/08-arnes-medicion-calibracion.md}.
 */
@EnabledIfSystemProperty(named = "k7", matches = "true")
@Tag("k7")
class CopilotK7HarnessIT extends AbstractIntegrationIT {

  private static final Logger LOG = LoggerFactory.getLogger(CopilotK7HarnessIT.class);
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final Duration TURN_TIMEOUT = Duration.ofMinutes(15);
  private static final Duration RUN_TIMEOUT = Duration.ofMinutes(15);
  private static final long POLL_MS = 500;
  private static final long RUN_POLL_MS = 2_000;
  private static final int STABILITY_GROUP = 3;
  private static final int MAX_CASES = 5;
  private static final int MIN_CASES = 3;
  private static final List<String> EXPECTS_PATCH = List.of("SCOPE", "FOCUS", "CRITERIA", "SKILLS", "CASES");
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, false, false);

  @Autowired ProviderCredentialRepository credentials;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository calibrationRuns;
  @Autowired AuthoringJobRunner authoringRunner;
  @Autowired GoldenSetProposalProperties proposalProperties;
  @Autowired CalibrationRepetitionProperties calibrationProperties;
  @Autowired SkillCatalogPort skillCatalog;

  /** Permiso de calibración de Cursos: no está levantado en tests, así que se resuelve como ALLOWED. */
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  /** Corte de un recorrido en un paso: el mensaje va al reporte. */
  private static final class StepFailed extends Exception {
    private static final long serialVersionUID = 1L;
    private final boolean notRun;

    StepFailed(String message) {
      this(message, false);
    }

    StepFailed(String message, boolean notRunParam) {
      super(message);
      this.notRun = notRunParam;
    }
  }

  /** Respuesta HTTP del servicio. */
  private record Resp(int status, JsonNode body) {
    String code() {
      return body.path("code").asText("");
    }
  }

  /** Datos fijos de la corrida. */
  private record Ctx(K7Settings settings, K7Budget budget, K7Checkpoint checkpoint, K7CountingProxy proxy,
      HarnessFakeProvider fake) { }

  /** Cursos calibrados y activos de esta ejecución: id del recorrido a id del curso. */
  private final Map<String, UUID> activeCourses = new LinkedHashMap<>();

  @Test
  void correrK7() throws Exception {
    K7Settings settings = K7Settings.fromSystemProperties();
    Files.createDirectories(settings.reportDir());
    K7Checkpoint checkpoint = K7Checkpoint.load(settings.checkpoint());
    String secrets;
    String upstream;
    HarnessFakeProvider fake = null;
    if (settings.provider() == Provider.REAL) {
      String key = System.getenv(CalibrationHarnessRunner.OPENCODE_KEY_ENV);
      if (key == null || key.isBlank()) {
        throw new IllegalStateException("Falta la variable de entorno " + CalibrationHarnessRunner.OPENCODE_KEY_ENV
            + " para k7.provider=real. No se corre sin credencial.");
      }
      secrets = json.writeValueAsString(Map.of("apiKey", key));
      upstream = CalibrationHarnessRunner.OPENCODE_BASE_URL;
    } else {
      fake = new HarnessFakeProvider(settings.seed(), settings.fake());
      fake.generatedBias(Integer.getInteger("k7.fake.bias", 0));
      secrets = "{\"apiKey\":\"sk-k7-fake\"}";
      upstream = fake.baseUrl();
    }
    K7Budget budget = new K7Budget(new HarnessBudget(MAX_CASES, proposalProperties.maxRegenerations(),
        proposalProperties.rehearsalRepetitions(), calibrationProperties.repetitions()),
        K7Scripts.maxMessagesOfAny());
    List<K7Result> results = new ArrayList<>();
    String stop = null;
    long refused;
    long spent;
    try (K7CountingProxy proxy = new K7CountingProxy(upstream, settings.maxCalls(), checkpoint.spent())) {
      Ctx ctx = new Ctx(settings, budget, checkpoint, proxy, fake);
      prepareModels(ctx, secrets);
      stop = runJourneys(ctx, results);
      refused = proxy.refused();
      spent = proxy.requests();
      checkpoint.spent(spent);
    } finally {
      if (fake != null) {
        fake.close();
      }
    }
    String name = "k7-" + LocalDate.now() + (settings.provider() == Provider.FAKE ? "-fake" : "") + ".md";
    String report = K7Report.render(new K7Report.Header(LocalDate.now().toString(), settings, budget.describe(),
        spent, refused, stop), results) + K7Report.realRunSection(budget, settings);
    Files.writeString(settings.reportDir().resolve(name), report);
    LOG.info("Reporte de K7: {}", settings.reportDir().resolve(name));
    if (settings.provider() == Provider.FAKE) {
      K7FakeChecks.verify(settings, results, stop);
    }
  }

  // ---------- Recorridos ----------

  private String runJourneys(Ctx ctx, List<K7Result> results) {
    K7Budget budget = ctx.budget();
    for (String id : ctx.settings().journeys()) {
      K7Script script = K7Scripts.of(id);
      K7Result stored = ctx.checkpoint().finished(id);
      if (stored != null) {
        LOG.info("Recorrido {} ya terminado en el checkpoint: no se repite", id);
        results.add(stored);
        continue;
      }
      long extra = script.challenge() && !hasActiveCourse() ? sourceRerunReserve(ctx) : 0;
      long spent = ctx.proxy().requests();
      if (!budget.fits(spent, ctx.settings().maxCalls(), extra)) {
        String why = "no empieza: reserva de " + (budget.journeyReserve() + extra) + " llamadas, gastadas " + spent
            + " de " + ctx.settings().maxCalls();
        results.add(K7Result.notRun(id, script.label(), why, budget.journeyReserve() + extra));
        return "Corte por tope de llamadas: el recorrido " + id + " " + why + ". Checkpoint guardado.";
      }
      K7Result result = runJourney(ctx, script, extra);
      if (!K7Result.NOT_RUN.equals(result.status())) {
        ctx.checkpoint().finish(result);
      }
      ctx.checkpoint().spent(ctx.proxy().requests());
      results.add(result);
      LOG.info("Recorrido {}: {} ({} llamadas)", id, result.status(), result.totalCalls());
    }
    return null;
  }

  private boolean hasActiveCourse() {
    return !activeCourses.isEmpty();
  }

  /** Si el desafío no tiene curso calibrado en esta ejecución (reanudación), se recalibra el primero que lo logró. */
  private long sourceRerunReserve(Ctx ctx) {
    boolean any = ctx.checkpoint().journeys().values().stream().anyMatch(K7Result::activated);
    return any ? ctx.budget().journeyReserve() : 0;
  }

  private K7Result runJourney(Ctx ctx, K7Script script, long extraReserve) {
    long reserved = ctx.budget().journeyReserve() + extraReserve;
    long callsBefore = ctx.proxy().requests();
    long limitedBefore = ctx.proxy().rateLimited();
    long startNanos = System.nanoTime();
    K7Tally tally = new K7Tally();
    String status = K7Result.COMPLETED;
    String reason = "";
    if (ctx.fake() != null) {
      ctx.fake().copilot(new K7FakeCopilot(script));
    }
    try {
      if (script.challenge() && !hasActiveCourse()) {
        rebuildSourceCourse(ctx, tally);
      }
      drive(ctx, script, tally);
    } catch (StepFailed failed) {
      status = failed.notRun ? K7Result.NOT_RUN : K7Result.STEP_FAILED;
      reason = failed.getMessage();
    } catch (Exception failure) {
      LOG.error("Recorrido {} falló por excepción", script.id(), failure);
      status = K7Result.STEP_FAILED;
      reason = "excepción del arnés (" + failure.getClass().getSimpleName() + "): "
          + String.valueOf(failure.getMessage()).replaceAll("\\s+", " ");
    }
    return tally.build(new K7Tally.Head(script.id(), script.label(), status, reason,
        ctx.proxy().requests() - callsBefore, ctx.proxy().rateLimited() - limitedBefore, reserved,
        (System.nanoTime() - startNanos) / 1_000_000));
  }

  /** Recalibra el primer curso que había quedado activo antes de reanudar, porque la base de esta ejecución es nueva. */
  private void rebuildSourceCourse(Ctx ctx, K7Tally tally) throws Exception {
    String sourceId = ctx.checkpoint().journeys().values().stream().filter(K7Result::activated)
        .map(K7Result::id).findFirst().orElse(null);
    if (sourceId == null) {
      return;
    }
    K7Script source = K7Scripts.of(sourceId);
    long before = ctx.proxy().requests();
    if (ctx.fake() != null) {
      ctx.fake().copilot(new K7FakeCopilot(source));
    }
    K7Tally setup = new K7Tally();
    drive(ctx, source, setup);
    if (ctx.fake() != null) {
      ctx.fake().copilot(new K7FakeCopilot(K7Scripts.of(K7Scripts.CHALLENGE)));
    }
    tally.addCalls("RECALIBRAR_CURSO_FUENTE", ctx.proxy().requests() - before);
    tally.checks.put("Curso fuente recalibrado por la reanudación", "sí (" + sourceId + ")");
  }

  // ---------- Un recorrido ----------

  /** Estado de un recorrido en marcha. */
  private static final class Journey {
    final K7Script script;
    final K7Tally tally;
    final UUID course;
    final UUID challenge;
    UUID sessionId;
    String sourceId = "";

    Journey(K7Script scriptParam, K7Tally tallyParam, UUID courseParam, UUID challengeParam) {
      this.script = scriptParam;
      this.tally = tallyParam;
      this.course = courseParam;
      this.challenge = challengeParam;
    }
  }

  private void drive(Ctx ctx, K7Script script, K7Tally tally) throws Exception {
    UUID course;
    UUID challenge = null;
    String sourceId = "";
    if (script.challenge()) {
      sourceId = activeCourses.containsKey(script.sourceJourney()) ? script.sourceJourney()
          : activeCourses.keySet().stream().findFirst().orElse(null);
      if (sourceId == null) {
        throw new StepFailed("ningún curso quedó calibrado y activo, así que no hay rúbrica que heredar", true);
      }
      course = activeCourses.get(sourceId);
      challenge = UUID.randomUUID();
    } else {
      course = UUID.randomUUID();
      ownCourse(course);
      seedMaterial(course, script);
    }
    Journey j = new Journey(script, tally, course, challenge);
    j.sourceId = sourceId;
    CourseSnapshot before = script.challenge() ? snapshot(course) : null;
    long mark = ctx.proxy().requests();
    Resp created = http(post(base(course) + "/sessions").content(challenge == null ? "{}"
        : "{\"challenge_id\":\"" + challenge + "\"}"), course);
    expect(created, "crear la sesión", 201, 200);
    j.sessionId = UUID.fromString(created.body().path("id").asText());
    if (script.challenge()) {
      tally.checks.put("Curso fuente", sourceId + " (hereda su rúbrica: own_rubric="
          + created.body().path("own_rubric").asText() + ")");
    }
    tally.addCalls("SESION", ctx.proxy().requests() - mark);

    for (String stage : List.of("SCOPE", "FOCUS", "CRITERIA", "SKILLS", "CASES")) {
      mark = ctx.proxy().requests();
      conversation(ctx, j, stage);
      if ("CASES".equals(stage)) {
        confirmCases(j);
      }
      advance(ctx, j, nextOf(stage));
      tally.addCalls(stage, ctx.proxy().requests() - mark);
      ctx.checkpoint().spent(ctx.proxy().requests());
    }
    rehearsal(ctx, j);
    UUID draftId = summaryAndHandoff(ctx, j);
    mark = ctx.proxy().requests();
    calibrate(ctx, j, draftId, before);
    tally.addCalls("CALIBRACION", ctx.proxy().requests() - mark);
    if (!script.challenge() && tally.activated) {
      activeCourses.put(script.id(), course);
    }
  }

  private static String nextOf(String stage) {
    List<String> order = List.of("SCOPE", "FOCUS", "CRITERIA", "SKILLS", "CASES", "REHEARSAL", "SUMMARY");
    return order.get(order.indexOf(stage) + 1);
  }

  // ---------- Etapas ----------

  /** El docente manda sus mensajes hasta que la etapa queda lista; si no, usa la edición manual. */
  private void conversation(Ctx ctx, Journey j, String stage) throws Exception {
    for (String text : j.script.messagesOf(stage)) {
      acceptPending(j);
      if (ready(session(j), stage)) {
        break;
      }
      chat(ctx, j, stage, text);
    }
    acceptPending(j);
    if (!ready(session(j), stage)) {
      manualFallback(ctx, j, stage);
    }
    if (!ready(session(j), stage)) {
      JsonNode now = session(j);
      throw new StepFailed(stage + " no se completa ni con la edición manual (decisión de skills "
          + now.path("skills_decision").asText() + ", skills " + now.path("bundle_draft").path("skills").size()
          + ", checklist " + now.path("checklist").toString().replaceAll("\\s+", " ") + ")");
    }
  }

  // El docente acepta las propuestas que el copiloto dejó pendientes: sin eso la
  // etapa no queda completa.
  private void acceptPending(Journey j) throws Exception {
    JsonNode proposals = session(j).path("pending_proposals");
    if (!proposals.isArray() || proposals.isEmpty()) {
      return;
    }
    ArrayNode ops = json.createArrayNode();
    for (JsonNode proposal : proposals) {
      ops.addObject().put("op", "accept_proposal").put("proposal_id", proposal.path("id").asText());
    }
    expect(patchDraft(j, ops), "aceptar las propuestas pendientes", 200);
    j.tally.teacherActions++;
  }

  private boolean ready(JsonNode session, String stage) {
    if ("CASES".equals(stage)) {
      return session.path("bundle_draft").path("golden_cases").size() >= MIN_CASES;
    }
    for (JsonNode group : session.path("checklist")) {
      if (stage.equals(group.path("stage").asText())) {
        return group.path("complete").asBoolean(false);
      }
    }
    return false;
  }

  private void chat(Ctx ctx, Journey j, String stage, String text) throws Exception {
    JsonNode session = session(j);
    long callsBefore = ctx.proxy().requests();
    long limitedBefore = ctx.proxy().rateLimited();
    long start = System.nanoTime();
    ObjectNode body = json.createObjectNode().put("text", text).put("revision", session.path("revision").asLong());
    Resp queued = http(post(base(j.course) + "/sessions/" + j.sessionId + "/turns")
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body.toString()), j.course);
    expect(queued, "mandar el turno de " + stage, 202);
    JsonNode result = settle(j, queued.body().path("id").asText());
    long millis = (System.nanoTime() - start) / 1_000_000;
    long modelCalls = ctx.proxy().requests() - callsBefore - (ctx.proxy().rateLimited() - limitedBefore);
    K7Tally tally = j.tally;
    tally.chatTurns++;
    tally.latenciesMs.add(millis);
    JsonNode turn = result.path("turn");
    String status = turn.path("status").asText();
    if ("FAILED".equals(status)) {
      tally.failedTurns++;
      if ("COPILOT_INVALID_RESPONSE".equals(turn.path("error_code").asText())) {
        tally.invalidPatchTurns++;
      }
    } else if (modelCalls >= K7Budget.CHAT_ATTEMPTS) {
      tally.invalidPatchTurns++;
    }
    if ("SUCCEEDED".equals(status) && EXPECTS_PATCH.contains(stage) && lastCopilotPatchIsEmpty(result.path("session"))) {
      tally.noPatchTurns++;
    }
    settlePending(j);
  }

  private static boolean lastCopilotPatchIsEmpty(JsonNode session) {
    JsonNode last = null;
    for (JsonNode turn : session.path("turns")) {
      if ("COPILOT".equals(turn.path("author").asText())) {
        last = turn;
      }
    }
    return last == null || !last.path("patch").isArray() || last.path("patch").isEmpty();
  }

  /** Un turno de casos que el chat dejó en cola (el pedido de casos del copiloto) se corre hasta el final. */
  private void settlePending(Journey j) throws Exception {
    JsonNode pending = session(j).path("pending_turn");
    while (pending.isObject() && !pending.isEmpty()) {
      JsonNode result = settle(j, pending.path("id").asText());
      if ("FAILED".equals(result.path("turn").path("status").asText())) {
        j.tally.failedTurns++;
      }
      pending = session(j).path("pending_turn");
    }
  }

  private void manualFallback(Ctx ctx, Journey j, String stage) throws Exception {
    ArrayNode ops = json.createArrayNode();
    String why;
    switch (stage) {
      case "SCOPE" -> {
        ObjectNode op = ops.addObject().put("op", "set_scope");
        if (j.script.challenge()) {
          op.put("kind", "CHALLENGE").put("challenge_id", j.challenge.toString()).put("own_rubric", false);
        } else {
          op.put("kind", "COURSE").putNull("challenge_id").put("own_rubric", false);
        }
        why = "el alcance no quedó fijado";
      }
      case "FOCUS" -> {
        j.script.dimensions().forEach(dim -> ops.add(K7FakeCopilot.upsert(dim, false)));
        why = "el copiloto no dejó 3 dimensiones con pesos que sumen 100";
      }
      case "CRITERIA" -> {
        for (Dim dim : j.script.dimensions()) {
          ops.add(K7FakeCopilot.upsert(dim, true));
          ops.add(K7FakeCopilot.levels(dim));
        }
        why = "faltaban criterios o los tres niveles";
      }
      case "SKILLS" -> {
        skillsFallback(ops, j.script);
        why = "la decisión sobre skills no quedó tomada";
      }
      case "CASES" -> {
        generateDirectly(ctx, j);
        j.tally.manualEdits.add(stage + ": el copiloto no pidió los casos; el docente los generó con el botón");
        return;
      }
      default -> throw new StepFailed("sin edición manual para " + stage);
    }
    Resp patched = patchDraft(j, ops);
    expect(patched, "la edición manual de " + stage, 200);
    j.tally.manualEdits.add(stage + ": " + why);
  }

  private void skillsFallback(ArrayNode ops, K7Script script) {
    if (script.challenge()) {
      ops.addObject().put("op", "set_skills_decision").put("inherit", true);
      return;
    }
    String key = script.useCatalogSkill() ? firstCatalogKey() : null;
    if (key != null) {
      ops.addObject().put("op", "select_skill").put("key", key);
      ops.addObject().put("op", "set_skills_decision").put("use_skills", true);
    } else {
      ops.addObject().put("op", "set_skills_decision").put("use_skills", false);
    }
  }

  private String firstCatalogKey() {
    var query = new SkillCatalogPort.CatalogQuery(null, null, null, "PUBLIC", null, null, "GLOBAL_PUBLIC");
    return skillCatalog.search(query).stream().map(SkillCatalogPort.CatalogEntry::skillKey)
        .filter(key -> key != null && !key.isBlank()).findFirst().orElse(null);
  }

  /** El botón «Generar casos» (operación 8): objetivos sobre las dimensiones que tiene el borrador. */
  private void generateDirectly(Ctx ctx, Journey j) throws Exception {
    JsonNode session = session(j);
    List<String> keys = new ArrayList<>();
    session.path("bundle_draft").path("dimensions").forEach(d -> keys.add(d.path("key").asText()));
    ObjectNode body = json.createObjectNode().put("revision", session.path("revision").asLong());
    ArrayNode cases = body.putArray("cases");
    for (List<Integer> row : j.script.targets()) {
      ObjectNode targets = cases.addObject().putObject("targets");
      for (int i = 0; i < keys.size(); i++) {
        targets.put(keys.get(i), row.get(i % row.size()));
      }
    }
    Resp queued = http(post(base(j.course) + "/sessions/" + j.sessionId + "/cases:generate")
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body.toString()), j.course);
    expect(queued, "generar los casos", 202);
    JsonNode result = settle(j, queued.body().path("id").asText());
    if (!"SUCCEEDED".equals(result.path("turn").path("status").asText())) {
      throw new StepFailed("la generación de casos terminó " + result.path("turn").path("status").asText() + " ("
          + result.path("turn").path("error_code").asText() + ")");
    }
  }

  /** El docente confirma las notas de cada caso desde la pantalla de casos (no cuenta como edición manual). */
  private void confirmCases(Journey j) throws Exception {
    JsonNode session = session(j);
    int total = Math.min(MAX_CASES, session.path("bundle_draft").path("golden_cases").size());
    ArrayNode ops = json.createArrayNode();
    for (int i = 0; i < total; i++) {
      ops.addObject().put("op", "confirm_case_notes").put("case", i);
    }
    expect(patchDraft(j, ops), "confirmar las notas de los casos", 200);
    j.tally.teacherActions += total;
  }

  private void advance(Ctx ctx, Journey j, String next) throws Exception {
    JsonNode session = session(j);
    Resp moved = http(post(base(j.course) + "/sessions/" + j.sessionId + "/stage")
        .content("{\"stage\":\"" + next + "\",\"revision\":" + session.path("revision").asLong() + "}"), j.course);
    if (moved.status() != 200) {
      throw new StepFailed("no avanza a " + next + ": " + moved.status() + " " + moved.code() + " "
          + moved.body().path("errors"));
    }
    j.tally.teacherActions++;
  }

  /** Ensayo de todos los casos; si falla, el docente lo saltea (con constancia) y sigue. */
  private void rehearsal(Ctx ctx, Journey j) throws Exception {
    long mark = ctx.proxy().requests();
    JsonNode session = session(j);
    ObjectNode body = json.createObjectNode().put("revision", session.path("revision").asLong());
    Resp queued = http(post(base(j.course) + "/sessions/" + j.sessionId + "/cases:rehearse")
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body.toString()), j.course);
    expect(queued, "ensayar los casos", 202);
    JsonNode result = settle(j, queued.body().path("id").asText());
    j.tally.teacherActions++;
    if (!"SUCCEEDED".equals(result.path("turn").path("status").asText())) {
      ArrayNode skip = json.createArrayNode();
      int total = session(j).path("bundle_draft").path("golden_cases").size();
      for (int i = 0; i < total; i++) {
        skip.addObject().put("op", "skip_rehearsal").put("case", i);
      }
      expect(patchDraft(j, skip), "saltear el ensayo", 200);
      j.tally.manualEdits.add("REHEARSAL: el ensayo terminó " + result.path("turn").path("status").asText()
          + " (" + result.path("turn").path("error_code").asText() + "); el docente lo salteó");
    }
    recordCases(j);
    for (String text : j.script.messagesOf("REHEARSAL")) {
      chat(ctx, j, "REHEARSAL", text);
    }
    advance(ctx, j, "SUMMARY");
    j.tally.addCalls("REHEARSAL", ctx.proxy().requests() - mark);
    ctx.checkpoint().spent(ctx.proxy().requests());
  }

  /** Detalle de cada caso: intentos de generación, tolerancia y desvío del ensayo contra la nota de referencia. */
  private void recordCases(Journey j) throws Exception {
    JsonNode session = session(j);
    JsonNode golden = session.path("bundle_draft").path("golden_cases");
    j.tally.cases.clear();
    for (JsonNode status : session.path("case_status")) {
      int index = status.path("index").asInt();
      JsonNode generation = status.path("generation");
      int attempts = generation.path("attempts").asInt(1);
      boolean outside = generation.path("outside_tolerance").asBoolean(false);
      int deviation = -1;
      JsonNode rehearsal = status.path("rehearsal_scores");
      if (rehearsal.isObject()) {
        deviation = 0;
        var names = rehearsal.fieldNames();
        while (names.hasNext()) {
          String key = names.next();
          JsonNode reference = golden.path(index).path("reference_scores").path(key);
          if (reference.isNumber()) {
            deviation = Math.max(deviation, Math.abs(rehearsal.path(key).asInt() - reference.asInt()));
          }
        }
      }
      j.tally.cases.add(new CaseDetail(index, attempts, outside, deviation,
          deviation > CaseDetail.REVIEW_POINTS));
    }
  }

  private UUID summaryAndHandoff(Ctx ctx, Journey j) throws Exception {
    long mark = ctx.proxy().requests();
    for (String text : j.script.messagesOf("SUMMARY")) {
      chat(ctx, j, "SUMMARY", text);
    }
    ArrayNode approve = json.createArrayNode();
    approve.addObject().put("op", "approve_summary");
    expect(patchDraft(j, approve), "aprobar el resumen", 200);
    j.tally.teacherActions++;
    JsonNode session = session(j);
    Resp handoff = http(post(base(j.course) + "/sessions/" + j.sessionId + "/handoff")
        .content("{\"revision\":" + session.path("revision").asLong() + "}"), j.course);
    if (handoff.status() != 200) {
      throw new StepFailed("la entrega respondió " + handoff.status() + " " + handoff.code() + " "
          + handoff.body().path("errors"));
    }
    j.tally.teacherActions++;
    UUID draft = UUID.fromString(handoff.body().path("calibration_draft_id").asText());
    Resp again = http(post(base(j.course) + "/sessions/" + j.sessionId + "/handoff")
        .content("{\"revision\":" + session.path("revision").asLong() + "}"), j.course);
    j.tally.checks.put("Entrega idempotente (repetirla devuelve el mismo borrador)",
        again.status() == 200 && draft.toString().equals(again.body().path("calibration_draft_id").asText())
            ? "OK" : "FALLA: " + again.status());
    j.tally.addCalls("RESUMEN_Y_ENTREGA", ctx.proxy().requests() - mark);
    return draft;
  }

  // ---------- Calibración y activación ----------

  private void calibrate(Ctx ctx, Journey j, UUID draft, CourseSnapshot before) throws Exception {
    drainCalibrationQueue();
    Resp launched = http(post("/api/llm/courses/" + j.course + "/calibration-drafts/" + draft + "/runs")
        .header("Idempotency-Key", UUID.randomUUID().toString()), j.course);
    expect(launched, "lanzar la calibración", 202);
    String runId = launched.body().path("id").asText();
    for (int i = 0; i < STABILITY_GROUP; i++) {
      worker.dispatch();
    }
    long deadline = System.nanoTime() + RUN_TIMEOUT.toNanos();
    JsonNode run = runOf(j, runId);
    while (!terminal(run.path("state").asText()) && System.nanoTime() < deadline) {
      Thread.sleep(RUN_POLL_MS);
      run = runOf(j, runId);
    }
    String state = run.path("state").asText();
    j.tally.runState = state;
    String code = run.hasNonNull("failure_code") ? run.get("failure_code").asText() : null;
    j.tally.verdict = "PASSED".equals(state)
        ? "mae=" + run.path("mae_final").asText("?") + ", error máximo=" + run.path("max_individual_error").asText("?")
        : (code == null ? "sin veredicto" : code) + ": " + run.path("failure_detail").asText("").replaceAll("\\s+", " ");
    if (!"PASSED".equals(state)) {
      j.tally.checks.put("Activación", "no aplica: la calibración terminó " + state);
    }
    j.tally.activated = "PASSED".equals(state) && activationHolds(j, runId);
    if (j.script.challenge() && before != null) {
      CourseSnapshot after = snapshot(j.course);
      j.tally.checks.put("Curso intacto (calibración activa, baseline, rúbrica y skills iguales antes y después)",
          before.equals(after) ? "OK" : "FALLA: antes " + before + ", después " + after);
    }
  }

  private boolean activationHolds(Journey j, String runId) {
    if (j.script.challenge()) {
      List<UUID> assigned = jdbc.queryForList(
          "select calibration_run_id from llm.challenge_calibration_assignments where challenge_id = ?",
          UUID.class, j.challenge);
      boolean ok = assigned.contains(UUID.fromString(runId));
      j.tally.checks.put("Asignada al desafío (rige solo el desafío)", ok ? "OK" : "FALLA: asignado " + assigned);
      return ok;
    }
    List<UUID> active = jdbc.queryForList("select calibration_run_id from llm.active_calibrations"
        + " where course_id = ?", UUID.class, j.course);
    boolean ok = active.contains(UUID.fromString(runId));
    j.tally.checks.put("Activada como calibración del curso", ok ? "OK" : "FALLA: activa " + active);
    return ok;
  }

  private JsonNode runOf(Journey j, String runId) throws Exception {
    Resp run = http(get("/api/llm/courses/" + j.course + "/calibrations/" + runId), j.course);
    expect(run, "leer la corrida", 200);
    return run.body();
  }

  private static boolean terminal(String state) {
    return "PASSED".equals(state) || "FAILED".equals(state) || "CANCELLED".equals(state);
  }

  /** La cola de calibración es global: se vacía lo que dejaron otros ITs para reclamar solo lo propio. */
  private void drainCalibrationQueue() {
    while (true) {
      var claimed = calibrationRuns.claimNextQueued();
      if (claimed.isEmpty()) {
        return;
      }
      calibrationRuns.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de K7");
    }
  }

  /** Lo que tiene que quedar igual en el curso cuando se calibra un desafío. */
  private record CourseSnapshot(List<UUID> activeRuns, List<UUID> baselines, List<UUID> rubrics, List<UUID> skills) { }

  private CourseSnapshot snapshot(UUID course) {
    List<UUID> active = jdbc.queryForList("select calibration_run_id from llm.active_calibrations"
        + " where course_id = ?", UUID.class, course);
    List<UUID> baselines = jdbc.queryForList("select baseline_id from llm.calibration_course_baselines"
        + " where course_id = ? order by created_at, baseline_id", UUID.class, course);
    List<UUID> rubrics = new ArrayList<>();
    List<UUID> skills = new ArrayList<>();
    for (UUID run : active) {
      rubrics.addAll(jdbc.queryForList("select rubric_version_id from llm.calibration_runs where id = ?",
          UUID.class, run));
      skills.addAll(jdbc.queryForList("select skill_version_id from llm.calibration_skill_snapshots"
          + " where calibration_run_id = ? order by execution_order, snapshot_id", UUID.class, run));
    }
    return new CourseSnapshot(active, baselines, rubrics, skills);
  }

  // ---------- HTTP ----------

  private String base(UUID course) {
    return "/api/llm/courses/" + course + "/calibration-copilot";
  }

  private Resp http(MockHttpServletRequestBuilder request, UUID course) throws Exception {
    var response = mvc.perform(asHumanTeacher(request, course)
        .header("X-Request-Id", "k7-" + UUID.randomUUID()).header("traceparent", TRACEPARENT))
        .andReturn().getResponse();
    String content = response.getContentAsString();
    return new Resp(response.getStatus(), content.isBlank() ? json.createObjectNode() : json.readTree(content));
  }

  private void expect(Resp resp, String what, int... allowed) throws StepFailed {
    for (int status : allowed) {
      if (resp.status() == status) {
        return;
      }
    }
    throw new StepFailed(what + ": respondió " + resp.status() + " " + resp.code() + " "
        + resp.body().path("errors"));
  }

  private JsonNode session(Journey j) throws Exception {
    Resp resp = http(get(base(j.course) + "/sessions/" + j.sessionId), j.course);
    expect(resp, "leer la sesión", 200);
    return resp.body();
  }

  private Resp patchDraft(Journey j, ArrayNode ops) throws Exception {
    ObjectNode body = json.createObjectNode().put("revision", session(j).path("revision").asLong());
    body.set("patch", ops);
    return http(patch(base(j.course) + "/sessions/" + j.sessionId + "/draft")
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body.toString()), j.course);
  }

  /** Corre la cola de a un trabajo hasta que el turno termina y devuelve {@code {turn, session}}. */
  private JsonNode settle(Journey j, String turnId) throws Exception {
    long deadline = System.nanoTime() + TURN_TIMEOUT.toNanos();
    while (true) {
      Resp resp = http(get(base(j.course) + "/sessions/" + j.sessionId + "/turns/" + turnId), j.course);
      expect(resp, "leer el turno", 200);
      String status = resp.body().path("turn").path("status").asText();
      if ("SUCCEEDED".equals(status) || "FAILED".equals(status)) {
        return resp.body();
      }
      if (System.nanoTime() > deadline) {
        throw new StepFailed("el turno " + turnId + " no terminó en " + TURN_TIMEOUT.toMinutes() + " minutos");
      }
      if (!authoringRunner.runNext()) {
        Thread.sleep(POLL_MS);
      }
    }
  }

  // ---------- Armado de datos y modelos ----------

  /** Material sintético del curso: un documento activo con un fragmento por texto del guion. */
  private void seedMaterial(UUID course, K7Script script) {
    UUID document = UUID.randomUUID();
    int chunks = script.material().size();
    jdbc.update("insert into llm.rag_documents(id, course_cohort_id, file_name, file_size_bytes, page_count,"
        + " chunk_count, active) values (?, ?, ?, 1000, ?, ?, true)", document, course,
        script.id() + "-apuntes.pdf", chunks, chunks);
    for (int i = 0; i < chunks; i++) {
      jdbc.update("insert into llm.rag_chunks(id, document_id, document_name, page_number, chunk_index, content)"
          + " values (?, ?, ?, ?, ?, ?)", UUID.randomUUID(), document, script.id() + "-apuntes.pdf", i + 1, i,
          script.material().get(i));
    }
  }

  /**
   * Un solo despliegue para toda la corrida: el del modelo, detrás del proxy contador. Atiende al evaluador (objetivo
   * de calibración), al generador de casos y al copiloto, como los deja el docente al configurar.
   */
  private void prepareModels(Ctx ctx, String secrets) throws IOException {
    jdbc.update("delete from llm.gateway_budget_policies where function_key in"
        + " ('EVALUATOR', 'GENERATOR', 'CALIBRATION_COPILOT')");
    for (String function : List.of("EVALUATOR", "GENERATOR", "CALIBRATION_COPILOT")) {
      jdbc.update("insert into llm.gateway_budget_policies (organization_id, policy_id, function_key, period_kind,"
          + " max_calls, max_tokens, max_cost_usd, reason) values ('a0000000-0000-4000-8000-000000000001'::uuid,"
          + " ?, ?, 'UTC_DAY', 100000, 100000000, 100000.0, 'K7 harness')", UUID.randomUUID(), function);
    }
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    Map<String, String> configuration = new LinkedHashMap<>();
    configuration.put("baseUrl", ctx.proxy().baseUrl());
    boolean fake = ctx.fake() != null;
    if (!fake) {
      configuration.put("sessionHeader", CalibrationHarnessRunner.OPENCODE_SESSION_HEADER);
    }
    String model = ctx.settings().model();
    var credential = credentials.create(new ProviderCredentialRepository.NewCredential("openai-compatible",
        "k7-" + model + "-" + UUID.randomUUID(), configuration, crypto.encrypt(secrets),
        fake ? "sk-k7-fake" : "opencode-go"), TEACHER);
    var descriptor = new ModelDescriptor(model, model, "test", CAPABILITIES,
        Map.of("runtime", "local-openai-compatible"));
    var deployment = credentials.createCandidate(credential.id(), descriptor, 3);
    credentials.markChatVerified(deployment.id());
    credentials.activate(deployment.id());
    jdbc.update("update llm.model_deployments set calibration_target = true, state = 'ENABLED',"
            + " capabilities = capabilities || cast(? as jsonb) where id = ?",
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}", deployment.id());
    for (String function : List.of("generator", "calibration_copilot")) {
      jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
              + " updated_at) values (?, ?, ?, true, now()) on conflict (organization_id, function) do update set"
              + " model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
          TestOrganization.ID, function, deployment.id());
    }
  }
}

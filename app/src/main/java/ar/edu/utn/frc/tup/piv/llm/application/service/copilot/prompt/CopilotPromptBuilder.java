package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotDelimiter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Arma el prompt del usuario de cada turno del copiloto (copiloto-prompt-v1.md §2). Todo dato va delimitado:
 * el texto del docente, el borrador, el historial, los materiales y los errores de un intento anterior. Nada
 * del docente o de los materiales se mezcla con las instrucciones. Como el contexto del curso sale de
 * {@link CopilotContext}, el enunciado llega ya sin solución. */
public final class CopilotPromptBuilder {

  /** Plantilla del prompt de sistema, en el mismo mecanismo que las demás de {@code prompts/evaluator-authoring/}. */
  static final String SYSTEM_PROMPT_RESOURCE = "prompts/evaluator-authoring/calibration-copilot-system-v1.txt";
  /** Marca que se agrega cuando el borrador se corta por el tope. */
  static final String DRAFT_CUT_MARK = "[borrador recortado: el resto no entra en el límite del prompt]";
  /** Marca de corte de un turno del historial. */
  static final String TURN_CUT_MARK = "…";

  /** Prompt de sistema, cargado una vez. */
  private static final String SYSTEM_PROMPT = loadSystemPrompt();

  private final CopilotPromptLimits limits;

  /** @param limits topes del prompt */
  public CopilotPromptBuilder(CopilotPromptLimits limits) {
    this.limits = Objects.requireNonNull(limits, "limits es obligatorio");
  }

  /** @return el prompt de sistema versionado, con la lista de operaciones permitidas */
  public static String systemPrompt() {
    return SYSTEM_PROMPT;
  }

  /** Un turno previo del historial.
   * @param author autor del turno: {@code TEACHER} o {@code COPILOT}
   * @param text texto del turno */
  public record HistoryTurn(String author, String text) { }

  /** Todo lo que el builder necesita para armar un turno.
   * @param stage etapa actual; tiene que ser un nombre de {@link CopilotStageNames}
   * @param focus ruta de foco del turno, o null si no hay foco
   * @param bundleDraft bundle v2 parcial actual
   * @param draftMeta metadatos del borrador (casos, ensayo, skills, resumen)
   * @param history turnos previos, del más viejo al más nuevo
   * @param context contexto del curso ya filtrado
   * @param teacherMessage mensaje del docente de este turno
   * @param previousErrors errores de validación del intento anterior; vacío si es el primer intento */
  public record Input(String stage, String focus, JsonNode bundleDraft, CopilotDraftMeta draftMeta,
      List<HistoryTurn> history, CopilotContext context, String teacherMessage,
      List<CopilotPatchViolation> previousErrors) {

    /** Copias defensivas y valores por defecto de las listas. */
    public Input {
      history = history == null ? List.of() : List.copyOf(history);
      previousErrors = previousErrors == null ? List.of() : List.copyOf(previousErrors);
      Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
      Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
      Objects.requireNonNull(context, "context es obligatorio");
      Objects.requireNonNull(teacherMessage, "teacherMessage es obligatorio");
    }
  }

  /** Arma el prompt del usuario de un turno.
   * @param in datos del turno
   * @return el prompt, con cada dato delimitado
   * @throws IllegalArgumentException si la etapa no existe o el foco tiene una forma inválida */
  public String build(Input in) {
    if (!CopilotStageNames.valid(in.stage())) {
      throw new IllegalArgumentException("etapa desconocida");
    }
    var prompt = new StringBuilder();
    prompt.append(CopilotDelimiter.block("etapa", in.stage())).append('\n');
    if (in.focus() != null && !in.focus().isBlank()) {
      CopilotFocus.parse(in.focus());
      prompt.append(CopilotDelimiter.block("foco", in.focus())).append('\n');
    }
    prompt.append(CopilotDelimiter.block("borrador", draftBody(in))).append('\n');
    prompt.append(CopilotDelimiter.block("historial", historyBody(in))).append('\n');
    for (String block : in.context().toPromptBlocks()) {
      prompt.append(block).append('\n');
    }
    if (!in.previousErrors().isEmpty()) {
      prompt.append(CopilotDelimiter.block("error_validacion", errorsBody(in.previousErrors())))
          .append('\n');
    }
    prompt.append(CopilotDelimiter.block("mensaje_docente", in.teacherMessage()));
    return prompt.toString();
  }

  /** Bundle parcial (cortado si excede el tope) y resumen del estado de casos, ensayo y decisiones. */
  private String draftBody(Input in) {
    String json = in.bundleDraft().toString();
    if (json.length() > limits.maxDraftChars()) {
      json = json.substring(0, limits.maxDraftChars()) + "\n" + DRAFT_CUT_MARK;
    }
    return "Bundle parcial (JSON):\n" + json + "\n\n" + stateBody(in.bundleDraft(), in.draftMeta());
  }

  /** Estado que el modelo necesita y no puede ver en el JSON: casos numerados desde 0, ensayo y decisiones. */
  private static String stateBody(JsonNode draft, CopilotDraftMeta meta) {
    var body = new StringBuilder("Estado del borrador:\n");
    int count = draft.path("golden_cases").size();
    if (count == 0) {
      body.append("Casos: ninguno todavía.\n");
    } else {
      body.append("Casos (índice desde 0, como en golden_cases):\n");
    }
    for (int i = 0; i < count; i++) {
      CaseStatus status = statusOf(meta, i);
      body.append("- índice ").append(i)
          .append(": notas ").append(status.status() == ReviewStatus.TO_REVIEW ? "por revisar" : "confirmadas")
          .append("; ensayo ").append(rehearsalText(status)).append('\n');
    }
    body.append("Decisión sobre skills: ").append(skillsText(meta)).append('\n');
    body.append("Resumen aprobado por el docente: ").append(meta.summaryApproved() ? "sí" : "no").append('\n');
    body.append("Rúbrica propia del desafío: ").append(meta.ownRubric() ? "sí" : "no").append('\n');
    return body.toString();
  }

  private static CaseStatus statusOf(CopilotDraftMeta meta, int index) {
    return meta.caseStatus().stream()
        .filter(status -> status.index() == index)
        .findFirst()
        .orElseGet(() -> CaseStatus.initial(index));
  }

  private static String rehearsalText(CaseStatus status) {
    return switch (status.rehearsal()) {
      case NONE -> "sin ensayar";
      case SKIPPED -> "salteado por el docente";
      case STALE -> "desactualizado, hay que volver a ensayarlo" + scoresText(status.rehearsalScores());
      case DONE -> "hecho" + scoresText(status.rehearsalScores());
    };
  }

  private static String scoresText(Map<String, Integer> scores) {
    if (scores == null || scores.isEmpty()) {
      return "";
    }
    var sorted = new TreeMap<>(scores);
    var parts = new ArrayList<String>();
    sorted.forEach((key, score) -> parts.add(key + "=" + score));
    return " (" + String.join(", ", parts) + ")";
  }

  private static String skillsText(CopilotDraftMeta meta) {
    return switch (meta.skillsDecision()) {
      case PENDING -> "pendiente";
      case USE -> "usar skills";
      case SKIP -> "sin skills";
    };
  }

  /** Los últimos turnos del historial, cada uno con su autor y texto cortado a su tope. */
  private String historyBody(Input in) {
    List<HistoryTurn> history = in.history();
    if (history.isEmpty()) {
      return "(sin turnos previos)";
    }
    int from = Math.max(0, history.size() - limits.historyTurns());
    var body = new StringBuilder();
    for (HistoryTurn turn : history.subList(from, history.size())) {
      body.append(turn.author()).append(": ").append(cut(turn.text(), limits.maxTurnChars())).append('\n');
    }
    return body.toString().stripTrailing();
  }

  /** Una línea por error, con código y ruta. El texto inválido del docente no se repite. */
  private static String errorsBody(List<CopilotPatchViolation> errors) {
    var body = new StringBuilder("El intento anterior no se pudo aplicar. Corregí estos errores:\n");
    for (CopilotPatchViolation error : errors) {
      body.append("- ").append(error.path()).append(' ').append(error.code()).append('\n');
    }
    return body.toString().stripTrailing();
  }

  private static String cut(String text, int max) {
    if (text == null) {
      return "";
    }
    return text.length() <= max ? text : text.substring(0, max) + TURN_CUT_MARK;
  }

  private static String loadSystemPrompt() {
    try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(SYSTEM_PROMPT_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Falta la plantilla " + SYSTEM_PROMPT_RESOURCE);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

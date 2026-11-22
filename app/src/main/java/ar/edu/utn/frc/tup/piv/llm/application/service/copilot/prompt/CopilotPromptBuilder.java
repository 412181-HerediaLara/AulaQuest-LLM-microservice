package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotDelimiter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Arma el prompt del usuario de cada turno del copiloto (copiloto-prompt-v1.md
 * §2). Todo dato va delimitado: el texto del docente, el borrador, el
 * historial, los materiales y los errores de un intento anterior. Nada del
 * docente o de los materiales se mezcla con las instrucciones. Como el contexto
 * del curso sale de {@link CopilotContext}, el enunciado llega ya sin solución.
 */
public final class CopilotPromptBuilder {

  /** Valor de {@code kind} del borrador de un desafío. */
  private static final String CHALLENGE = "CHALLENGE";
  /** Plantilla del prompt de sistema (carpeta prompts/evaluator-authoring). */
  static final String SYSTEM_PROMPT_RESOURCE = "prompts/evaluator-authoring/calibration-copilot-system-v1.txt";
  /** Marca que se agrega cuando el borrador se corta por el tope. */
  static final String DRAFT_CUT_MARK = "[borrador recortado: el resto no entra en el límite del prompt]";
  /** Marca de corte de un turno del historial. */
  static final String TURN_CUT_MARK = "…";

  /** Tamaño inicial del prompt armado. */
  private static final int PROMPT_SIZE_HINT = 4096;
  /** Etiqueta del turno sin mensaje del docente: la apertura de una etapa. */
  static final String OPENING_TAG = "apertura_etapa";
  /**
   * Dato que va en la etapa de apertura: el código ya la abrió,
   * no hay texto del docente.
   */
  static final String OPENING_BODY = "El docente acaba de llegar a esta etapa y no escribió nada. "
      + "Abrila según las reglas de APERTURA DE ETAPA.";
  /** Tamaño inicial del cuerpo de un bloque. */
  private static final int BODY_SIZE_HINT = 512;
  /** Prompt de sistema, cargado una vez. */
  private static final String SYSTEM_PROMPT = loadSystemPrompt();

  /** Topes del prompt. */
  private final CopilotPromptLimits limits;

  /** @param promptLimits topes del prompt */
  public CopilotPromptBuilder(CopilotPromptLimits promptLimits) {
    this.limits = Objects.requireNonNull(promptLimits, "limits es obligatorio");
  }

  /**
   * @return el prompt de sistema versionado, con la lista de operaciones
   *     permitidas
   */
  public static String systemPrompt() {
    return SYSTEM_PROMPT;
  }

  /**
   * Un turno previo del historial.
   * @param author autor del turno: {@code TEACHER} o {@code COPILOT}
   * @param text texto del turno
   */
  public record HistoryTurn(String author, String text) { }

  // Todo lo que el builder necesita para armar un turno. Componentes: stage
  // (etapa, no nula); focus (ruta de foco, o null); bundleDraft (bundle v2
  // parcial); draftMeta (casos, ensayo, skills, resumen); history (turnos
  // previos, del más viejo al más nuevo); context (contexto del curso ya
  // filtrado); teacherMessage (mensaje del docente); previousErrors (errores
  // del intento anterior; vacío si es el primero); challengeFrozen (el desafío
  // ya tiene su calibración congelada); stageComplete (el checklist que calcula
  // el código da por completa la etapa: es la misma regla que habilita pasar
  // de etapa).
  public record Input(CopilotStage stage, String focus, JsonNode bundleDraft, CopilotDraftMeta draftMeta,
      List<HistoryTurn> history, CopilotContext context, String teacherMessage,
      List<CopilotPatchViolation> previousErrors, boolean challengeFrozen, boolean stageComplete) {

    /** Valida los campos obligatorios. */
    public Input {
      Objects.requireNonNull(stage, "stage es obligatoria");
      Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
      Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
      Objects.requireNonNull(context, "context es obligatorio");
    }

    /** @return el historial, o vacío si era nulo */
    public List<HistoryTurn> history() {
      return copyOrEmpty(history);
    }

    /** @return los errores del intento anterior, o vacío si era nulo */
    public List<CopilotPatchViolation> previousErrors() {
      return copyOrEmpty(previousErrors);
    }

    private static <T> List<T> copyOrEmpty(List<T> items) {
      return items == null ? List.of() : List.copyOf(items);
    }
  }

  /**
   * Arma el prompt del usuario de un turno.
   * @param in datos del turno
   * @return el prompt, con cada dato delimitado
   * @throws IllegalArgumentException si el foco tiene una forma inválida
   */
  public String build(Input in) {
    var prompt = new StringBuilder(PROMPT_SIZE_HINT);
    // Guía de estilo: texto de la plataforma, no un dato del docente.
    line(prompt, CopilotStyleGuide.block(in.stage(), in.draftMeta().guide()));
    block(prompt, "etapa", in.stage().name());
    line(prompt, checklistLine(in));
    if (in.focus() != null && !in.focus().isBlank()) {
      CopilotFocus.parse(in.focus());
      block(prompt, "foco", in.focus());
    }
    block(prompt, "borrador", draftBody(in));
    block(prompt, "historial", historyBody(in));
    for (String part : in.context().toPromptBlocks()) {
      line(prompt, part);
    }
    if (!in.previousErrors().isEmpty()) {
      prompt.append(CopilotDelimiter.block("error_validacion", errorsBody(in.previousErrors())))
          .append('\n');
    }
    if (in.teacherMessage() == null) {
      // Apertura de etapa: no hay mensaje del docente, va un dato propio.
      block(prompt, OPENING_TAG, OPENING_BODY);
    } else {
      prompt.append(CopilotDelimiter.block("mensaje_docente", in.teacherMessage()));
    }
    return prompt.toString();
  }

  /**
   * Bundle parcial (cortado si excede el tope) y resumen del estado de casos,
   * ensayo y decisiones.
   * @param in datos del turno
   * @return el cuerpo del bloque {@code borrador}
   */
  private String draftBody(Input in) {
    String json = withoutReferenceScores(in.bundleDraft()).toString();
    if (json.length() > limits.maxDraftChars()) {
      json = json.substring(0, limits.maxDraftChars()) + "\n" + DRAFT_CUT_MARK;
    }
    return "Bundle parcial (JSON):\n" + json + "\n\n" + stateBody(in.bundleDraft(), in.draftMeta(), in.challengeFrozen());
  }

  /**
   * Lo que dice el checklist sobre la etapa. Completa: el modelo sugiere
   * la siguiente y no vuelve a preguntar.
   * @param in datos del turno
   * @return la línea del checklist
   */
  private static String checklistLine(Input in) {
    CopilotStage[] stages = CopilotStage.values();
    int next = in.stage().ordinal() + 1;
    if (!in.stageComplete() || next > CopilotStage.SUMMARY.ordinal()) {
      return "Checklist de la etapa: " + (in.stageComplete() ? "completo." : "incompleto.");
    }
    return "Checklist de la etapa: completo. Etapa siguiente: " + stages[next].name()
        + ". Sugerila con stage_suggestion y no pidas otra confirmación: el docente la toca con un botón.";
  }

  /**
   * Copia del borrador sin la nota de referencia de cada nivel: el modelo
   * redacta conducta y ejemplo, y las notas las fija el código. Así no ve
   * números de nivel en el borrador.
   * @param draft bundle parcial; no se modifica
   * @return copia sin {@code reference_score} en {@code dimensions[].levels}
   */
  static JsonNode withoutReferenceScores(JsonNode draft) {
    JsonNode copy = draft.deepCopy();
    for (JsonNode dimension : copy.path("dimensions")) {
      for (JsonNode level : dimension.path("levels")) {
        if (level instanceof ObjectNode node) {
          node.remove("reference_score");
        }
      }
    }
    return copy;
  }

  /**
   * Estado que el modelo necesita y no puede ver en el JSON: casos numerados
   * desde 0, ensayo y decisiones.
   * @param draft bundle parcial
   * @param meta metadatos del borrador
   * @param challengeFrozen si el desafío ya tiene su calibración congelada
   * @return el resumen de estado
   */
  private static String stateBody(JsonNode draft, CopilotDraftMeta meta, boolean challengeFrozen) {
    var body = new StringBuilder(BODY_SIZE_HINT);
    line(body, "Estado del borrador:");
    int count = draft.path("golden_cases").size();
    if (count == 0) {
      line(body, "Casos: ninguno todavía.");
    } else {
      line(body, "Casos (índice desde 0, como en golden_cases):");
    }
    for (int i = 0; i < count; i++) {
      CaseStatus status = statusOf(meta, i);
      String notes = status.status() == ReviewStatus.TO_REVIEW ? "por revisar" : "confirmadas";
      line(body, "- índice " + i + ": notas " + notes + "; ensayo " + rehearsalText(status));
    }
    line(body, "Decisión sobre skills: " + skillsText(meta));
    line(body, "Resumen aprobado por el docente: " + (meta.summaryApproved() ? "sí" : "no"));
    line(body, "Rúbrica propia del desafío: " + (meta.ownRubric() ? "sí" : "no"));
    if (CHALLENGE.equals(draft.path("kind").asText(null))) {
      line(body, "Alcance de lo que se calibra: si el docente aprueba, la calibración rige solo para este desafío"
          + " desde el próximo intento; el curso queda igual. Decíselo en el resumen.");
      if (challengeFrozen) {
        line(body, "El desafío ya está congelado (tiene intentos calificados): la calibración nueva no lo"
            + " reemplaza. Decíselo en el resumen.");
      }
    }
    return body.toString();
  }

  /**
   * Agrega un bloque delimitado y un salto de línea.
   * @param out salida donde se agrega
   * @param tag etiqueta del bloque
   * @param body contenido del bloque
   */
  private static void block(StringBuilder out, String tag, String body) {
    line(out, CopilotDelimiter.block(tag, body));
  }

  /**
   * Agrega una línea con su salto.
   * @param out salida donde se agrega
   * @param text texto de la línea
   */
  private static void line(StringBuilder out, String text) {
    out.append(text).append('\n');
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
      case INHERIT -> "heredar las skills del curso";
    };
  }

  /**
   * Los últimos turnos del historial, cada uno con su autor y texto cortado a
   * su tope.
   * @param in datos del turno
   * @return el cuerpo del bloque {@code historial}
   */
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

  /**
   * Una línea por error, con código y ruta. El texto inválido del docente no se
   * repite.
   * @param errors violaciones del intento anterior
   * @return el cuerpo del bloque {@code error_validacion}
   */
  private static String errorsBody(List<CopilotPatchViolation> errors) {
    var body = new StringBuilder("El intento anterior no se pudo aplicar. Corregí estos errores:\n");
    for (CopilotPatchViolation error : errors) {
      body.append("- ").append(error.path()).append(' ').append(error.code())
          .append(": ").append(correctionOf(error.code())).append('\n');
    }
    return body.toString().stripTrailing();
  }

  /**
   * Qué hacer para corregir cada código. Son instrucciones fijas de la
   * plataforma: nunca incluyen texto del docente.
   * @param code código de la violación
   * @return la instrucción concreta de corrección
   */
  static String correctionOf(String code) {
    return switch (code) {
      case CopilotPatchViolation.REQUIRED -> "un criterio que no está en el borrador necesita nombre, peso "
          + "y descripción completos, aunque ya exista en la rúbrica vigente";
      case CopilotPatchViolation.UNKNOWN_DIMENSION -> "ese criterio no existe en el borrador: "
          + "primero crealo con upsert_dimension completo";
      case CopilotPatchViolation.OUT_OF_FOCUS -> "con foco, solo se toca el elemento del foco";
      case CopilotPatchViolation.OPENING_WITHOUT_PROPOSAL -> "esta etapa abre con una propuesta: "
          + "mandá el patch completo, o no digas que dejaste una propuesta";
      case CopilotPatchViolation.TOO_MANY_DIMENSIONS -> "un borrador admite hasta 10 criterios: "
          + "quitá alguno antes de agregar";
      case CopilotPatchViolation.RUBRIC_INHERITED -> "la rúbrica del desafío es la del curso: "
          + "no la edites, cambiá a rúbrica propia si hace falta";
      case CopilotPatchViolation.INVALID_TYPE, CopilotPatchViolation.INVALID_VALUE -> "revisá el tipo y el valor "
          + "de ese campo según el formato de las operaciones";
      default -> "corregí ese campo según el formato de las operaciones";
    };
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

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import java.util.List;

/** Elige el prompt de un turno del tutor: el de siempre (v1) cuando no hay
 * material del curso, y el que lo incluye (v2) cuando la capa 3 encontró algo.
 * Sin material el prompt no cambia: apagar la capa 3 no altera al tutor. */
@SuppressWarnings("PMD.CommentSize")
final class TutorPrompts {
  /** Versión del prompt socrático sin material del curso. */
  static final String BASE_VERSION = "v1";
  /** Versión del prompt cuando el turno lleva material del curso (#4398). */
  static final String MATERIAL_VERSION = "v2";
  /** Extensión de los archivos de prompt. */
  private static final String EXTENSION = ".txt";

  /** Selector of the system prompt per assistance level. */
  private final AssistancePromptCatalog catalog = new AssistancePromptCatalog();
  /** Plantillas del turno sin material. */
  private final TutorPromptTemplate base;
  /** Plantillas del turno con material del curso. */
  private final TutorPromptTemplate withMaterial;

  /** Carga las dos versiones de las plantillas, una sola vez. */
  TutorPrompts() {
    this.base = template(BASE_VERSION);
    this.withMaterial = template(MATERIAL_VERSION);
  }

  private static TutorPromptTemplate template(String version) {
    return new TutorPromptTemplate(
        "system-" + version + EXTENSION, "user-" + version + EXTENSION);
  }

  /** @param challengeId se conserva por compatibilidad; ya no se imprime
   * @param studentMessage mensaje del alumno
   * @param history turnos recientes de la conversación
   * @param fragments material del curso; vacío si el turno va sin material
   * @return los dos prompts del turno y la versión que se registra */
  Rendered render(
      Object challengeId, String studentMessage, List<Message> history, List<String> fragments) {
    return render(challengeId, studentMessage, history, fragments, "es");
  }

  /** @param challengeId se conserva por compatibilidad; ya no se imprime
   * @param studentMessage mensaje del alumno
   * @param history turnos recientes de la conversación
   * @param fragments material del curso; vacío si el turno va sin material
   * @param language código de idioma de la plataforma ("es" o "en")
   * @return los dos prompts del turno y la versión que se registra */
  Rendered render(
      Object challengeId,
      String studentMessage,
      List<Message> history,
      List<String> fragments,
      String language) {
    return render(challengeId, studentMessage, history, fragments, language, null);
  }

  /** @param challengeId se conserva por compatibilidad; ya no se imprime
   * @param studentMessage mensaje del alumno
   * @param history turnos recientes de la conversación
   * @param fragments material del curso; vacío si el turno va sin material
   * @param language código de idioma de la plataforma ("es" o "en")
   * @param hintStep hint ladder rung requested, {@code null} meaning 1 (today's prompt)
   * @return los dos prompts del turno y la versión que se registra */
  Rendered render(
      Object challengeId,
      String studentMessage,
      List<Message> history,
      List<String> fragments,
      String language,
      Integer hintStep) {
    boolean hasMaterial = !fragments.isEmpty();
    TutorPromptTemplate template = hasMaterial ? withMaterial : base;
    var system = catalog.tutor(hintStep, template.buildSystemPrompt(),
        hasMaterial ? MATERIAL_VERSION : BASE_VERSION);
    return new Rendered(
        system.system(),
        template.buildUserPrompt(challengeId, studentMessage, history, fragments, language),
        system.version());
  }

  /** @param system prompt de sistema
   * @param user prompt de usuario
   * @param version versión de prompt que se guarda con el mensaje */
  record Rendered(String system, String user, String version) { }
}

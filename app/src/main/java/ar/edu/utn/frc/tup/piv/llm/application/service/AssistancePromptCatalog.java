package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.HintStep;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Single selector of the system prompt for every assistance level. The socratic
 * tutor and the assistant share it, so unifying them later is a change of
 * caller, not of prompts. Level N1 (socratic, rung 1 or no rung) keeps the
 * existing {@code system-v1/v2} files untouched, so a request without {@code
 * assistance} behaves exactly as before. */
public final class AssistancePromptCatalog {
  /** Version tag of the hint-ladder prompt, followed by the rung. */
  static final String LADDER_VERSION = "n2-s";
  /** Version tag of the ASSISTED prompt. */
  static final String ASSISTED_VERSION = "assisted-v1";
  /** Version tag of the AGENT prompt. */
  static final String AGENT_VERSION = "agent-v2";
  /** Directory of the tutor prompts. */
  private static final String TUTOR_DIR = "prompts/tutor/";
  /** Directory of the assistant prompts. */
  private static final String ASSISTANT_DIR = "prompts/assistant/";
  /** Ladder prompt file. */
  private static final String LADDER_FILE = "system-n2.txt";
  /** Separator between the prompt body and the rung directive. */
  private static final String PARAGRAPH = "\n\n";
  /** Prompts already read from the classpath. */
  private final Map<String, String> cache;

  /** Starts with no prompt read yet. */
  public AssistancePromptCatalog() {
    this.cache = new ConcurrentHashMap<>();
  }

  /** System prompt and the version recorded with the answer.
   * @param system prompt text
   * @param version prompt version */
  public record Prompt(String system, String version) { }

  /** Prompt of the socratic tutor.
   * @param hintStep rung requested, {@code null} meaning 1
   * @param n1System prompt level N1 already uses (system-v1 or system-v2),
   *     returned unchanged for rung 1
   * @param n1Version version of that prompt
   * @return the prompt for the rung */
  public Prompt tutor(Integer hintStep, String n1System, String n1Version) {
    int rung = HintStep.orDefault(hintStep);
    if (rung <= HintStep.IDEA) {
      return new Prompt(n1System, n1Version);
    }
    String directive = read(TUTOR_DIR + "hint-step-" + rung + ".txt");
    return new Prompt(read(TUTOR_DIR + LADDER_FILE) + PARAGRAPH + directive, LADDER_VERSION + rung);
  }

  /** Prompt of the assistant.
   * @param assistance level of the request
   * @return the prompt of the level; the socratic level uses the tutor prompt */
  public Prompt assistant(Assistance assistance) {
    return switch (assistance) {
      case ASSISTED -> new Prompt(read(ASSISTANT_DIR + "system-assisted.txt"), ASSISTED_VERSION);
      case AGENT -> new Prompt(read(ASSISTANT_DIR + "system-agent.txt"), AGENT_VERSION);
      case SOCRATIC_TUTOR -> new Prompt(read(TUTOR_DIR + "system-v1.txt"), TutorPrompts.BASE_VERSION);
    };
  }

  private String read(String path) {
    return cache.computeIfAbsent(path, AssistancePromptCatalog::load);
  }

  private static String load(String path) {
    ClassLoader loader = Thread.currentThread().getContextClassLoader();
    try (InputStream in = loader != null
        ? loader.getResourceAsStream(path) : AssistancePromptCatalog.class.getResourceAsStream("/" + path)) {
      if (in == null) {
        throw new IllegalStateException("Missing prompt resource: " + path);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
    } catch (java.io.IOException exception) {
      throw new IllegalStateException("Unreadable prompt resource: " + path, exception);
    }
  }
}

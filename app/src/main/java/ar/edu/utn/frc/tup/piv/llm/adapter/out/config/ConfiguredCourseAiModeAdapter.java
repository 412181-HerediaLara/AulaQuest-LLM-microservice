package ar.edu.utn.frc.tup.piv.llm.adapter.out.config;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Modo de IA tomado de una propiedad global (LLM-EP02-H04).
 * Por defecto {@code NO_AI}: sin configuración explícita no se gasta. */
@Component
public class ConfiguredCourseAiModeAdapter implements CourseAiModePort {
  /** Modo global aplicado a toda cohorte. */
  private final CourseAiMode mode;

  /** @param configuredMode valor de {@code llm.courses.ai-mode}; si no se
   * reconoce equivale a {@code NO_AI}. */
  public ConfiguredCourseAiModeAdapter(
      @Value("${llm.courses.ai-mode:NO_AI}") String configuredMode) {
    this.mode = parse(configuredMode);
  }

  /** {@inheritDoc} */
  @Override
  public CourseAiMode modeOf(UUID courseCohortId) {
    return courseCohortId == null ? CourseAiMode.UNKNOWN : mode;
  }

  private static CourseAiMode parse(String value) {
    if (value == null) {
      return CourseAiMode.NO_AI;
    }
    return switch (value.trim().toUpperCase(Locale.ROOT)) {
      case "AI_ENABLED" -> CourseAiMode.AI_ENABLED;
      default -> CourseAiMode.NO_AI;
    };
  }
}

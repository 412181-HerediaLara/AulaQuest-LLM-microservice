package ar.edu.utn.frc.tup.piv.llm.adapter.out.settings;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Respuesta provisional del dato "el curso usa IA": una propiedad global.
 * Se reemplaza por la lectura del dato por cohorte de Courses (ref 7692)
 * cuando ese servicio lo publique. */
@Component
public class GlobalCourseAiEnabledAdapter implements CourseAiEnabledPort {
  /** Valor global de {@code llm.consumption.course-ai-enabled}. */
  private final boolean enabled;

  /** @param enabledParam si los cursos usan IA mientras no haya dato */
  public GlobalCourseAiEnabledAdapter(
      @Value("${llm.consumption.course-ai-enabled:true}") boolean enabledParam) {
    this.enabled = enabledParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
    return Optional.of(enabled);
  }
}

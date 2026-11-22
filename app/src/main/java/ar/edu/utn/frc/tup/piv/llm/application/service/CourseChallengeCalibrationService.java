package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseChallengeCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseChallengeCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

// Alimenta la sección "Desafíos del curso" del panel. El aviso de curso
// más nuevo (KD7) se calcula al leer, sin eventos ni notificaciones.
/** Cómo se califica cada desafío y si hay sesión del copiloto abierta. */
@Service
public class CourseChallengeCalibrationService {
  /** Lectura de la calibración que rige a cada desafío. */
  private final CourseChallengeCalibrationPort calibrations;
  /** Sesiones del copiloto: solo se consulta si hay una activa. */
  private final CopilotSessionStore sessions;

  /** @param calibrationsParam lectura de la calibración de cada desafío
   * @param sessionsParam sesiones del copiloto */
  public CourseChallengeCalibrationService(CourseChallengeCalibrationPort calibrationsParam,
      CopilotSessionStore sessionsParam) {
    this.calibrations = calibrationsParam;
    this.sessions = sessionsParam;
  }

  /** @param courseId curso
   * @param actor docente que mira el panel
   * @return un ítem por desafío del curso */
  public List<Item> list(UUID courseId, CallerIdentity actor) {
    UUID teacher = Objects.requireNonNull(actor.delegatedUserId(), "El docente delegado es obligatorio");
    UUID organization = OrganizationScopeContext.current()
        .orElseThrow(() -> new IllegalStateException("La lectura del panel no tiene organización fijada"));
    return calibrations.byCourse(courseId).stream()
        .map(row -> new Item(row,
            sessions.findActive(organization, teacher, courseId, row.challengeId()).isPresent()))
        .toList();
  }

  /** @param calibration cómo se califica el desafío
   * @param copilotSessionActive el docente tiene sesión del copiloto activa */
  public record Item(CourseChallengeCalibration calibration, boolean copilotSessionActive) { }
}

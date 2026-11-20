package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Modo de la key del alumno con el que se atiende hoy un intento. */
@Component
public class StudentKeyLiveMode {
  /** Política vigente de cada curso. */
  private final CourseStudentKeyPolicyPort policies;

  // Dependency injected by Spring.
  StudentKeyLiveMode(CourseStudentKeyPolicyPort policiesParam) {
    this.policies = policiesParam;
  }

  /** El modo congelado, salvo que fuera {@code STUDENT_ONLY} y el curso
   * ya cayera al sistema. Nunca endurece ni activa la key.
   * @param organizationId organización del intento
   * @param courseCohortId curso del intento
   * @param frozenMode modo que congeló la práctica
   * @return el modo efectivo */
  @Transactional(readOnly = true)
  public String effective(UUID organizationId, UUID courseCohortId, String frozenMode) {
    if (!StudentKeyRouting.STUDENT_ONLY.equals(frozenMode) || organizationId == null || courseCohortId == null
        || policies.find(organizationId, courseCohortId)
            .filter(policy -> StudentKeyRouting.STUDENT_THEN_SYSTEM.equals(policy.practiceMode())).isEmpty()) {
      return frozenMode;
    }
    return StudentKeyRouting.STUDENT_THEN_SYSTEM;
  }
}

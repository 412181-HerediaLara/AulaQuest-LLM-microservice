package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;

/** Guarda de cohorte, independiente del algoritmo de retries y breakers.
 * @param guard guarda existente, opcional en fixtures históricos
 * @param enforce configuración de modo IA existente */
record GatewayCourseAccess(CourseAiGuard guard, boolean enforce) {
  void check(GatewayExecutor.Spec<?> spec) {
    if (enforce && guard != null) {
      guard.requireForCall(spec == null ? null : spec.attribution(),
          spec == null || spec.target() == null ? null : spec.target().provider());
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Los miembros del equipo evaluador que una calibración pudo reunir además de
 * A: B y el árbitro. Con alguno sin asignar el equipo está incompleto y la
 * calibración corre con A solo.
 * @param evaluatorB evaluador B, o {@code null} si no está asignado
 * @param arbiter árbitro, o {@code null} si no está asignado */
record CalibrationTeam(Member evaluatorB, Member arbiter) {
  /** Equipo sin B ni árbitro. */
  static final CalibrationTeam NONE = new CalibrationTeam(null, null);

  // Un miembro del equipo: el deployment que responde por él, con su credencial
  // activa, su modelo, su versión (puede ser nula) y sus capacidades.
  record Member(UUID deploymentId, CalibrationCredential credential, String providerKey, String modelId,
      String modelVersion, CalibrationModelCapabilities capabilities) { }

  /** @return si están B y el árbitro */
  boolean complete() {
    return evaluatorB != null && arbiter != null;
  }

  /** @return las funciones del equipo que quedaron sin asignar */
  List<ModelFunction> missing() {
    List<ModelFunction> missing = new ArrayList<>();
    if (evaluatorB == null) {
      missing.add(ModelFunction.EVALUATOR_B);
    }
    if (arbiter == null) {
      missing.add(ModelFunction.EVALUATOR_ARBITER);
    }
    return List.copyOf(missing);
  }
}

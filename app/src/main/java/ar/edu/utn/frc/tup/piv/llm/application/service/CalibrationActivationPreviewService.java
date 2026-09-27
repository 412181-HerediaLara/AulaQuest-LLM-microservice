package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ChallengeCalibrationAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Previsualiza el impacto de activar una nueva calibración sin migrar nada
 * todavía. */
@Service
public class CalibrationActivationPreviewService {
  /** Repositorio de asignaciones calibración↔desafío. */
  private final ChallengeCalibrationAssignmentRepository r;

  /** @param rParam repositorio de asignaciones calibración↔desafío */
  public CalibrationActivationPreviewService(ChallengeCalibrationAssignmentRepository rParam) {
    this.r = rParam;
  }

  /** @param course id del curso/cohorte
   * @param next id de la calibración candidata a activar
   * @return desafíos afectados si se activara {@code next} en lugar */
  public CalibrationMigrationPreview preview(UUID course, UUID next) {
    return r.preview(course, next);
  }
}

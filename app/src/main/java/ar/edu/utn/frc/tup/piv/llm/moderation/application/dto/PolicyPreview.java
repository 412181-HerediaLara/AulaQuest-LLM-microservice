package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyDiff;
import java.util.List;

/** @param version versión examinada (MOD-H10b)
 * @param goldenVersion golden con el que está pareada
 * @param activeVersion la que rige, nula si rige el application.yml
 * @param diff cambios contra la que rige
 * @param exams un examen por proveedor que se pudo examinar
 * @param meetsTarget true si todos los que deciden alcanzan el piso */
public record PolicyPreview(
    int version,
    int goldenVersion,
    Integer activeVersion,
    List<PolicyDiff.Change> diff,
    List<ProviderExam> exams,
    boolean meetsTarget) {

  /** Copias inmutables. */
  public PolicyPreview {
    diff = List.copyOf(diff);
    exams = List.copyOf(exams);
  }

  /** @param decides true si este proveedor decide y por eso bloquea la activación
   * @param exam el examen, sin textos */
  public record ProviderExam(boolean decides, ExamResult exam) {
  }
}

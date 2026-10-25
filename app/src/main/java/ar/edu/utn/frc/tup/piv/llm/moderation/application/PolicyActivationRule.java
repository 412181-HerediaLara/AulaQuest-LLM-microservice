package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Regla para activar una versión (MOD-H10b): tiene que tener un examen guardado
 * contra su golden pareado de cada proveedor que decide, y ese examen tiene que
 * llegar al piso (90 % de lo que debe bloquearse y ningún falso positivo). Si
 * no llega, solo se activa con el motivo de una excepción. Un proveedor que no
 * decide no bloquea nada. Sin examen no hay excepción que valga. */
@Component
public class PolicyActivationRule {

  /** Golden y exámenes guardados. */
  private final ModerationGoldenPort golden;
  /** Proveedores y cuáles deciden. */
  private final ModerationProvidersPort providers;

  /** @param goldenParam golden y exámenes guardados
   * @param providersParam proveedores y cuáles deciden */
  public PolicyActivationRule(
      ModerationGoldenPort goldenParam, ModerationProvidersPort providersParam) {
    this.golden = goldenParam;
    this.providers = providersParam;
  }

  /** @param record versión que se quiere activar
   * @param exceptionReason motivo de la excepción, o null
   * @throws PolicyRuleViolation exam_missing si falta el examen de un proveedor
   *     que decide, exam_not_met si no llega al piso y no hay excepción */
  public void require(PolicyRecord record, String exceptionReason) {
    List<String> deciding = providers.deciding();
    List<ExamResult> exams = golden.exams(record.examHash(), record.corpus().goldenVersion());
    List<ExamResult> compatible = exams.stream().filter(exam -> configurationMatches(exam)).toList();
    List<ExamResult> latest = deciding.stream().map(id -> lastOf(compatible, id))
        .flatMap(Optional::stream).toList();
    if (deciding.isEmpty() || latest.size() < deciding.size()) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.INVALID, "exam_missing",
          "La versión no tiene un examen guardado: corré la vista previa");
    }
    boolean excepted = exceptionReason != null && !exceptionReason.isBlank();
    if (!excepted && !latest.stream().allMatch(ExamResult::meetsTarget)) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.INVALID, "exam_not_met",
          "El examen no llega al 90 % o tiene falsos positivos: pedí una excepción con motivo");
    }
  }

  private boolean configurationMatches(ExamResult exam) {
    return providers.cacheable().stream().filter(classifier -> classifier.providerId().equals(exam.provider()))
        .flatMap(classifier -> classifier.config().stream()).findFirst()
        .map(config -> ModerationPolicyPreviewService.classifierFingerprint(config)
            .equals(exam.pairing().classifierFingerprint()))
        .orElse(false);
  }

  private static Optional<ExamResult> lastOf(List<ExamResult> exams, String provider) {
    return exams.stream().filter(e -> e.provider().equals(provider)).reduce((a, b) -> b);
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.List;

/** MOD-H10b: los IT que activan una versión necesitan el examen que exige la activación. Guarda uno por
 * cada proveedor que decide, atado a la pareja (política, golden) de la versión. */
final class PolicyExams {

  private PolicyExams() { }

  /** Un examen que llega al piso: 10 de 10 bloqueados y ningún falso positivo. */
  static void passing(ModerationGoldenPort golden, ModerationProvidersPort providers, PolicyRecord record) {
    save(golden, providers, record, new ExamResult.Tally(20, 10, 10, 10), List.of());
  }

  /** Un examen que no llega: 5 de 10 bloqueados. */
  static void failing(ModerationGoldenPort golden, ModerationProvidersPort providers, PolicyRecord record) {
    save(golden, providers, record, new ExamResult.Tally(20, 10, 5, 5), List.of());
  }

  private static void save(
      ModerationGoldenPort golden,
      ModerationProvidersPort providers,
      PolicyRecord record,
      ExamResult.Tally tally,
      List<String> falsePositives) {
    for (String provider : providers.deciding()) {
      golden.saveExam(new ExamResult(
          new ExamResult.Pairing(record.examHash(), record.corpus().goldenVersion(),
              providers.cacheable().stream().filter(c -> c.providerId().equals(provider))
                  .flatMap(c -> c.config().stream()).findFirst().orElseThrow().identityFingerprint()),
          provider, tally, new ExamResult.Failures(falsePositives, List.of()), null));
    }
  }
}

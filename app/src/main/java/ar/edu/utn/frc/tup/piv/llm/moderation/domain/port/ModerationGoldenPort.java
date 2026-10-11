package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenVersion;
import java.util.List;
import java.util.Optional;

/** Persistencia del golden versionado y de los exámenes (MOD-H12). Lo
 * guardado no se modifica ni se borra. */
public interface ModerationGoldenPort {

  /** @return la versión más nueva, si ya se sembró la v1 */
  Optional<GoldenVersion> latest();

  /** @return todas las versiones, de la más nueva a la más vieja */
  List<GoldenVersion> versions();

  /** @param version número de versión
   * @return la foto de sus casos, en orden de referencia */
  List<CorpusCase> cases(int version);

  /** @param version versión nueva
   * @param cases foto completa de sus casos */
  void save(GoldenVersion version, List<CorpusCase> cases);

  /** @param result examen a guardar */
  void saveExam(ExamResult result);

  /** @param policyHash hash de la política
   * @param goldenVersion versión del golden
   * @return los exámenes de esa pareja, del más viejo al más nuevo */
  List<ExamResult> exams(String policyHash, int goldenVersion);
}

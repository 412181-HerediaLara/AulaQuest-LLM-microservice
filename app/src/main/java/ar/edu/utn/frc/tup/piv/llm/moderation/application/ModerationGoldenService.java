package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateCorpusCaseCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.GoldenWrite;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusAuditEntry;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCaseRules;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPolicy;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenChange;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenLabels;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Golden set versionado e inmutable (MOD-H12). Cada cambio crea una versión
 * nueva con su diff; las anteriores no se tocan. Comparte con el corpus el
 * candado y la auditoría, así que cada cambio es una sola transacción. */
@Service
public class ModerationGoldenService {

  /** Acción de auditoría de un alta. */
  private static final String ACTION_CREATE = "CREATE";
  /** Acción de auditoría de un reetiquetado. */
  private static final String ACTION_UPDATE = "UPDATE";
  /** Motivo de la semilla. */
  private static final String SEED_REASON = "seed v1 from corpus";

  /** Casos del corpus. */
  private final ModerationCorpusPort corpus;
  /** Versiones del golden y exámenes. */
  private final ModerationGoldenPort golden;

  /** @param corpusParam casos del corpus
   * @param goldenParam versiones del golden y exámenes */
  public ModerationGoldenService(ModerationCorpusPort corpusParam,
      ModerationGoldenPort goldenParam) {
    this.corpus = corpusParam;
    this.golden = goldenParam;
  }

  /** Crea la v1 con los casos que hoy tiene el golden. Si ya existe no hace
   * nada, así que dos instancias arrancando a la vez no la duplican.
   * @return true si la creó */
  @Transactional
  public boolean seedIfEmpty() {
    corpus.lockForWrite();
    if (golden.latest().isPresent()) {
      return false;
    }
    List<CorpusCase> cases = corpus.all(CorpusDataset.GOLDEN);
    golden.save(new GoldenVersion(new GoldenVersion.Lineage(1, GoldenLabels.hash(cases), null),
        new GoldenVersion.Provenance(SEED_REASON, null), cases.size(), List.of(), null), cases);
    return true;
  }

  /** @return todas las versiones, de la más nueva a la más vieja */
  @Transactional(readOnly = true)
  public List<GoldenVersion> versions() {
    return golden.versions();
  }

  /** Agrega un caso al golden: nace una versión nueva con el caso incluido.
   * @param command datos del caso, motivo y ADMIN
   * @return el caso, la versión del golden y la versión del corpus
   * @throws CorpusRuleViolation si rompe una regla del corpus o el mensaje ya
   *     está en el calibration set */
  @Transactional
  public GoldenWrite addCase(CreateCorpusCaseCommand command) {
    int corpusVersion = corpus.lockForWrite();
    GoldenVersion parent = latest();
    CorpusCase draft = new CorpusCase(null, corpus.nextGoldenRef(), CorpusDataset.GOLDEN,
        command.candidate(), command.context(), command.label());
    CorpusCaseRules.validate(draft);
    CorpusCaseRules.requireNoCalibrationOverlap(
        draft.candidate(), corpus.all(CorpusDataset.CALIBRATION));
    CorpusCase saved = corpus.insert(draft);
    corpus.audit(new CorpusAuditEntry(corpusVersion, ACTION_CREATE, null, saved,
        command.change().actor(), command.change().reason()));
    int version = saveVersion(parent, corpus.all(CorpusDataset.GOLDEN), command.change());
    return new GoldenWrite(saved, version, corpusVersion);
  }

  /** Reetiqueta el golden según una política. Solo si cambió el mapa nace una
   * versión nueva; con el mismo mapa no hace nada. Los textos no cambian.
   * @param policy política unánime
   * @param change motivo y ADMIN que lo piden
   * @return la versión nueva, o vacío si no cambió nada
   * @throws CorpusRuleViolation si la política no es unánime */
  @Transactional
  public Optional<GoldenVersion> deriveVersion(CorpusPolicy policy, ChangeContext change) {
    if (!policy.isUnanimous()) {
      throw new CorpusRuleViolation("policy_not_unanimous",
          "La política tiene categorías no unánimes: no se puede derivar el golden");
    }
    int corpusVersion = corpus.lockForWrite();
    GoldenVersion parent = latest();
    List<CorpusCase> current = corpus.all(CorpusDataset.GOLDEN);
    List<CorpusCase> relabeled = GoldenLabels.relabel(current, policy);
    if (GoldenLabels.diff(golden.cases(parent.version()), relabeled).isEmpty()) {
      return Optional.empty();
    }
    for (int i = 0; i < current.size(); i++) {
      relabel(current.get(i), relabeled.get(i), corpusVersion, change);
    }
    int version = saveVersion(parent, relabeled, change);
    return golden.versions().stream().filter(v -> v.version() == version).findFirst();
  }

  /** @param result examen a guardar, atado a su (política, golden)
   * @throws IllegalArgumentException si la versión del golden no existe */
  @Transactional
  public void saveExam(ExamResult result) {
    if (golden.versions().stream().noneMatch(v -> v.version() == result.goldenVersion())) {
      throw new IllegalArgumentException("No existe la versión del golden");
    }
    golden.saveExam(result);
  }

  /** @param policyHash hash de la política
   * @param goldenVersion versión del golden
   * @return los exámenes de esa pareja, del más viejo al más nuevo */
  @Transactional(readOnly = true)
  public List<ExamResult> exams(String policyHash, int goldenVersion) {
    return golden.exams(policyHash, goldenVersion);
  }

  private GoldenVersion latest() {
    return golden.latest().orElseThrow(
        () -> new IllegalStateException("El golden no tiene versión 1: falta la semilla"));
  }

  private int saveVersion(GoldenVersion parent, List<CorpusCase> after, ChangeContext change) {
    List<GoldenChange> diff = GoldenLabels.diff(golden.cases(parent.version()), after);
    int version = parent.version() + 1;
    golden.save(new GoldenVersion(
        new GoldenVersion.Lineage(version, GoldenLabels.hash(after), parent.version()),
        new GoldenVersion.Provenance(change.reason(), change.actor()), after.size(), diff,
        null), after);
    return version;
  }

  private void relabel(CorpusCase before, CorpusCase after, int corpusVersion,
      ChangeContext change) {
    if (before.label().severity() != after.label().severity()) {
      CorpusCase saved = corpus.update(after);
      corpus.audit(new CorpusAuditEntry(corpusVersion, ACTION_UPDATE, before, saved,
          change.actor(), change.reason()));
    }
  }
}

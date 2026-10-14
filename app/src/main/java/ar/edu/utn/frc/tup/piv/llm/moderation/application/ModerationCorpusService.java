package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CorpusWrite;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateCorpusCaseCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.UpdateCorpusCaseCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusAuditEntry;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCaseNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCaseRules;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategories;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategoryCount;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusFilter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusOverlap;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusSuggestion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Casos de uso del corpus de moderación editable por el ADMIN (MOD-H09).
 * Cada alta, edición o baja es una sola transacción: caso, auditoría y
 * versión nueva, o nada. Solo se edita el set de calibración. */
@Service
public class ModerationCorpusService {

  /** Acción de auditoría de un alta. */
  private static final String ACTION_CREATE = "CREATE";
  /** Acción de auditoría de una edición. */
  private static final String ACTION_UPDATE = "UPDATE";
  /** Acción de auditoría de una baja. */
  private static final String ACTION_DELETE = "DELETE";

  /** Mínimo de caracteres que busca el buscador. */
  public static final int MIN_QUERY_LENGTH = 2;
  /** Máximo de sugerencias de cada tipo. */
  public static final int MAX_SUGGESTIONS = 10;

  /** Persistencia del corpus. */
  private final ModerationCorpusPort corpus;

  /** @param corpusParam persistencia del corpus */
  public ModerationCorpusService(ModerationCorpusPort corpusParam) {
    this.corpus = corpusParam;
  }

  /** @param filter filtros del listado
   * @param page número de página, desde 0
   * @param size casos por página
   * @return la página pedida */
  @Transactional(readOnly = true)
  public CorpusPage list(CorpusFilter filter, int page, int size) {
    return corpus.list(filter, page, size);
  }

  /** @return la versión vigente del corpus */
  @Transactional(readOnly = true)
  public int currentVersion() {
    return corpus.currentVersion();
  }

  /** @return los casos de cada categoría en cada set */
  @Transactional(readOnly = true)
  public List<CorpusCategoryCount> categoryCounts() {
    return corpus.categoryCounts();
  }

  /** @param dataset set a exportar
   * @return todos sus casos, en orden de referencia */
  @Transactional(readOnly = true)
  public List<CorpusCase> export(CorpusDataset dataset) {
    return corpus.all(dataset);
  }

  /** Sugerencias del buscador: casos y categorías que contienen el texto,
   * sin distinguir tildes, mayúsculas ni signos.
   * @param query lo que escribió el ADMIN
   * @return hasta 10 casos y hasta 10 categorías; vacío si no hay coincidencias
   * @throws IllegalArgumentException si tiene menos de 2 caracteres útiles */
  @Transactional(readOnly = true)
  public Suggestions suggest(String query) {
    String normalized = query == null ? "" : CorpusOverlap.normalize(query);
    if (normalized.length() < MIN_QUERY_LENGTH) {
      throw new IllegalArgumentException(
          "q must have at least 2 letters or digits");
    }
    List<String> categories = CorpusCategories.names().stream()
        .filter(name -> name.replace('_', ' ').contains(normalized))
        .limit(MAX_SUGGESTIONS).toList();
    return new Suggestions(corpus.suggest(normalized, MAX_SUGGESTIONS),
        categories);
  }

  /** Resultado del buscador.
   * @param cases casos que contienen el texto
   * @param categories categorías que contienen el texto */
  public record Suggestions(List<CorpusSuggestion> cases,
      List<String> categories) {
  }

  /** Agrega un caso al set de calibración.
   * @param command datos del caso, motivo y ADMIN
   * @return el caso guardado y la versión nueva
   * @throws ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation
   *     si rompe una regla del corpus */
  @Transactional
  public CorpusWrite create(CreateCorpusCaseCommand command) {
    int version = corpus.lockForWrite();
    CorpusCase draft = new CorpusCase(null, corpus.nextCalibrationRef(),
        CorpusDataset.CALIBRATION, command.candidate(), command.context(),
        command.label());
    CorpusCaseRules.validate(draft);
    CorpusCaseRules.requireNoGoldenOverlap(draft.candidate(), corpus.golden());
    CorpusCase saved = corpus.insert(draft);
    corpus.audit(entry(version, ACTION_CREATE, null, saved, command.change()));
    return new CorpusWrite(saved, version);
  }

  /** Edita un caso del set de calibración.
   * @param command campos nuevos, motivo y ADMIN
   * @return el caso guardado y la versión nueva
   * @throws CorpusCaseNotFoundException si el caso no existe
   * @throws ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation
   *     si rompe una regla del corpus */
  @Transactional
  public CorpusWrite update(UpdateCorpusCaseCommand command) {
    int version = corpus.lockForWrite();
    CorpusCase before = load(command.id());
    CorpusCaseRules.requireEditable(before);
    CorpusCase merged = merge(before, command);
    CorpusCaseRules.validate(merged);
    if (!merged.candidate().equals(before.candidate())) {
      CorpusCaseRules.requireNoGoldenOverlap(merged.candidate(), corpus.golden());
    }
    if (!merged.label().category().equals(before.label().category())) {
      requireSpareCase(before);
    }
    CorpusCase saved = corpus.update(merged);
    corpus.audit(entry(version, ACTION_UPDATE, before, saved, command.change()));
    return new CorpusWrite(saved, version);
  }

  /** Borra un caso del set de calibración.
   * @param id caso a borrar
   * @param change motivo y ADMIN que lo piden
   * @return el caso borrado y la versión nueva
   * @throws CorpusCaseNotFoundException si el caso no existe
   * @throws ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusRuleViolation
   *     si es del golden o el último */
  @Transactional
  public CorpusWrite delete(UUID id, ChangeContext change) {
    int version = corpus.lockForWrite();
    CorpusCase before = load(id);
    CorpusCaseRules.requireEditable(before);
    requireSpareCase(before);
    corpus.delete(id);
    corpus.audit(entry(version, ACTION_DELETE, before, null, change));
    return new CorpusWrite(before, version);
  }

  private void requireSpareCase(CorpusCase corpusCase) {
    CorpusCaseRules.requireSpareCase(corpus.countByCategory(
        CorpusDataset.CALIBRATION, corpusCase.label().category()));
  }

  private CorpusCase load(UUID id) {
    return corpus.find(id).orElseThrow(() -> new CorpusCaseNotFoundException(id));
  }

  private static CorpusAuditEntry entry(int version, String action,
      CorpusCase before, CorpusCase after, ChangeContext change) {
    return new CorpusAuditEntry(version, action, before, after, change.actor(),
        change.reason());
  }

  private static CorpusCase merge(CorpusCase before, UpdateCorpusCaseCommand cmd) {
    CorpusCase.Label old = before.label();
    UpdateCorpusCaseCommand.LabelPatch patch = cmd.label();
    CorpusCase.Label label = new CorpusCase.Label(
        patch.category() != null ? patch.category() : old.category(),
        patch.severity() != null ? patch.severity() : old.severity(),
        patch.block() != null ? patch.block() : old.block(),
        patch.doubtful() != null ? patch.doubtful() : old.doubtful(),
        patch.notes() != null ? patch.notes() : old.notes(),
        old.secondAnnotation());
    return new CorpusCase(before.id(), before.caseRef(), before.dataset(),
        cmd.candidate() != null ? cmd.candidate() : before.candidate(),
        cmd.context() != null ? cmd.context() : before.context(), label);
  }
}

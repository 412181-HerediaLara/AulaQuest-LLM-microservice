package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ActivatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.SavePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPolicy;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyActivation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRules;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyVersion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Versiones de política y su activación (MOD-H10a). Guardar y activar toman
 * el mismo candado: dos admins a la vez no se pisan, y activar exige la
 * versión que el ADMIN vio vigente. Las demás instancias toman el cambio por
 * consulta periódica; esta lo toma cuando quien llama refresca el recargador
 * después de que la transacción cierra. */
@Service
public class ModerationPolicyService {

  /** Número de la primera versión, que no tiene padre. */
  private static final int FIRST_VERSION = 1;

  /** Versiones y activaciones. */
  private final ModerationPolicyPort policies;
  /** Versiones del golden, para parear. */
  private final ModerationGoldenPort golden;
  /** Casos del corpus, de donde sale la política. */
  private final ModerationCorpusPort corpus;
  /** Regla de activación: examen guardado y piso. */
  private final PolicyActivationRule rule;
  /** Deriva el golden pareado con la política. */
  private final ModerationGoldenService goldenService;

  /** @param policiesParam versiones y activaciones
   * @param goldenParam versiones del golden
   * @param corpusParam casos del corpus
   * @param goldenServiceParam golden versionado
   * @param ruleParam regla de activación */
  public ModerationPolicyService(
      ModerationPolicyPort policiesParam,
      ModerationGoldenPort goldenParam,
      ModerationCorpusPort corpusParam,
      ModerationGoldenService goldenServiceParam,
      PolicyActivationRule ruleParam) {
    this.rule = ruleParam;
    this.policies = policiesParam;
    this.golden = goldenParam;
    this.corpus = corpusParam;
    this.goldenService = goldenServiceParam;
  }

  /** Guarda una versión con la política que sale del calibration set y el
   * golden pareado, que se crea si la política cambió el mapa del corpus. No
   * la activa. Todo en una transacción: si algo falla no queda un golden suelto.
   * @param command umbrales, mapas del proveedor, motivo y ADMIN
   * @return la versión guardada
   * @throws PolicyRuleViolation igual que {@link #save} */
  @Transactional
  public PolicyRecord createFromCorpus(CreatePolicyCommand command) {
    requireChange(command.change());
    CorpusPolicy derived = CorpusPolicy.derive(corpus.all(CorpusDataset.CALIBRATION));
    if (!derived.isUnanimous()) {
      throw invalid("policy_not_unanimous", "La política del corpus tiene categorías no unánimes");
    }
    int goldenVersion = goldenService.deriveVersion(derived, command.change())
        .map(GoldenVersion::version).orElseGet(this::latestGoldenVersion);
    return save(new SavePolicyCommand(derived, command.thresholds(), command.categories(),
        command.categoryMap(), goldenVersion, command.change()));
  }

  /** Guarda una versión nueva, pareada con una del golden. No la activa.
   * @param command datos de la política, motivo y ADMIN
   * @return la versión guardada
   * @throws PolicyRuleViolation si falta motivo o ADMIN, el corpus no es
   *     unánime, no existe el golden o las categorías se contradicen */
  @Transactional
  public PolicyRecord save(SavePolicyCommand command) {
    requireChange(command.change());
    if (!command.corpus().isUnanimous()) {
      throw invalid("policy_not_unanimous", "La política del corpus tiene categorías no unánimes");
    }
    requireGolden(command.goldenVersion());
    int version = policies.lockForWrite();
    PolicyRecord record = new PolicyRecord(
        new PolicyVersion(version, command.thresholds(), command.categories()),
        new PolicyRecord.Corpus(command.corpus().hash(), command.corpus().severityByCategory(),
            command.categoryMap(), command.goldenVersion()),
        new PolicyRecord.Origin(version == FIRST_VERSION ? null : version - 1,
            command.change().reason(), command.change().actor()),
        null);
    PolicyRules.validate(record);
    policies.save(record);
    return policies.find(version).orElseThrow();
  }

  /** Hace regir una versión. Con la misma clave devuelve la activación ya
   * hecha. Pasar a una versión menor que la vigente es volver atrás.
   * @param command versión, la que el ADMIN vio vigente, motivo y clave
   * @return la activación registrada
   * @throws PolicyRuleViolation si falta motivo o ADMIN, no existe la versión,
   *     la vigente cambió, ya rige, o la clave era de otra versión */
  @Transactional
  public PolicyActivation activate(ActivatePolicyCommand command) {
    requireChange(command.change());
    policies.lockForWrite();
    Optional<PolicyActivation> repeated = repeated(command);
    if (repeated.isPresent()) {
      return repeated.get();
    }
    PolicyRecord target = policies.find(command.version()).orElseThrow(() ->
        new PolicyRuleViolation(PolicyRuleViolation.Kind.NOT_FOUND,
            "policy_version_not_found", "No existe esa versión de política"));
    Integer current = policies.activeVersion().orElse(null);
    requireExpected(command, current);
    rule.require(target, command.exceptionReason());
    PolicyActivation.Action action = current != null && command.version() < current
        ? PolicyActivation.Action.ROLLBACK : PolicyActivation.Action.ACTIVATE;
    return policies.activate(
        new PolicyActivation.Change(command.version(), current, action),
        new PolicyActivation.Provenance(command.change().actor(), command.change().reason(),
            command.exceptionReason()),
        command.idempotencyKey());
  }

  /** @return todas las versiones, de la más nueva a la más vieja */
  @Transactional(readOnly = true)
  public List<PolicyRecord> versions() {
    return policies.versions();
  }

  /** @return el registro de activaciones, de la más nueva a la más vieja */
  @Transactional(readOnly = true)
  public List<PolicyActivation> activations() {
    return policies.activations();
  }

  /** @return la versión que rige, o vacío si rige el application.yml */
  @Transactional(readOnly = true)
  public Optional<Integer> activeVersion() {
    return policies.activeVersion();
  }

  private Optional<PolicyActivation> repeated(ActivatePolicyCommand command) {
    if (command.idempotencyKey() == null) {
      return Optional.empty();
    }
    Optional<PolicyActivation> found = policies.activationByKey(command.idempotencyKey());
    if (found.isPresent() && found.get().change().policyVersion() != command.version()) {
      throw conflict("idempotency_key_reused", "Esa clave ya se usó para otra versión");
    }
    return found;
  }

  private static void requireExpected(ActivatePolicyCommand command, Integer current) {
    if (!Objects.equals(command.expectedActive(), current)) {
      throw conflict("active_version_changed",
          "La política vigente cambió desde que la viste: volvé a comparar");
    }
    if (current != null && current == command.version()) {
      throw conflict("already_active", "Esa versión ya rige");
    }
  }

  private int latestGoldenVersion() {
    return golden.latest().map(GoldenVersion::version).orElseThrow(() ->
        new PolicyRuleViolation(PolicyRuleViolation.Kind.NOT_FOUND,
            "golden_version_not_found", "Todavía no hay una versión del golden"));
  }

  private void requireGolden(int goldenVersion) {
    if (golden.versions().stream().noneMatch(v -> v.version() == goldenVersion)) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.NOT_FOUND,
          "golden_version_not_found", "No existe la versión del golden");
    }
  }

  private static void requireChange(ChangeContext change) {
    if (change == null || change.actor() == null) {
      throw invalid("actor_required", "Falta el ADMIN que hace el cambio");
    }
    if (change.reason() == null || change.reason().isBlank()) {
      throw invalid("reason_required", "Falta el motivo del cambio");
    }
  }

  private static PolicyRuleViolation invalid(String code, String message) {
    return new PolicyRuleViolation(PolicyRuleViolation.Kind.INVALID, code, message);
  }

  private static PolicyRuleViolation conflict(String code, String message) {
    return new PolicyRuleViolation(PolicyRuleViolation.Kind.CONFLICT, code, message);
  }
}

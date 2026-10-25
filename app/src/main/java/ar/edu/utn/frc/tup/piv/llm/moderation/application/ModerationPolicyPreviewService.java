package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyPreview;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyDiff;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyExam;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.StoredProviderResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Vista previa de una versión de política (MOD-H10b): la diferencia con la que
 * rige y el examen contra su golden pareado, con las respuestas ya guardadas.
 * El examen de los proveedores que deciden se guarda por (política, golden) y
 * es el que mira la activación. Los que no deciden solo informan, y solo si
 * tienen todas las respuestas. */
@Service
public class ModerationPolicyPreviewService {

  /** Versiones de política. */
  private final ModerationPolicyPort policies;
  /** Casos del golden pareado y exámenes. */
  private final ModerationGoldenPort golden;
  /** Respuestas guardadas. */
  private final ModerationProviderResponsePort responses;
  /** Proveedores habilitados y cuáles deciden. */
  private final ModerationProvidersPort providers;

  /** @param policiesParam versiones de política
   * @param goldenParam golden y exámenes
   * @param responsesParam respuestas guardadas
   * @param providersParam proveedores habilitados */
  public ModerationPolicyPreviewService(
      ModerationPolicyPort policiesParam,
      ModerationGoldenPort goldenParam,
      ModerationProviderResponsePort responsesParam,
      ModerationProvidersPort providersParam) {
    this.policies = policiesParam;
    this.golden = goldenParam;
    this.responses = responsesParam;
    this.providers = providersParam;
  }

  /** @param version versión a examinar
   * @return la diferencia, el examen por proveedor y si alcanza el piso
   * @throws PolicyRuleViolation si la versión no existe, no hay proveedores que
   *     decidan o falta alguna respuesta de los que deciden */
  @Transactional
  public PolicyPreview preview(int version) {
    PolicyRecord record = policies.find(version).orElseThrow(() ->
        new PolicyRuleViolation(PolicyRuleViolation.Kind.NOT_FOUND, "policy_version_not_found",
            "No existe esa versión de política"));
    List<String> deciding = providers.deciding();
    if (deciding.isEmpty()) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.INVALID, "provider_not_enabled",
          "No hay un proveedor que decida y se pueda examinar");
    }
    List<CorpusCase> cases = golden.cases(record.corpus().goldenVersion());
    SeverityClassifier policy = record.policy().toClassifier();
    List<PolicyPreview.ProviderExam> exams = new ArrayList<>();
    Map<String, Object> missing = new HashMap<>();
    for (ModerationClassifierPort classifier : providers.cacheable()) {
      ProviderConfig config = classifier.config().orElseThrow();
      boolean decides = deciding.contains(config.provider());
      Optional<Map<String, ClassificationResult>> answers = answersOf(cases, config);
      if (answers.isPresent()) {
        exams.add(new PolicyPreview.ProviderExam(decides,
            PolicyExam.run(policy, config.provider(), new ExamResult.Pairing(record.examHash(),
                record.corpus().goldenVersion(), classifierFingerprint(config)), cases, answers.get())));
      } else if (decides) {
        missing.put(config.provider(), cases.size() - found(cases, config));
      }
    }
    if (!missing.isEmpty()) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.CONFLICT, "responses_missing",
          "Faltan respuestas guardadas para examinar", Map.of("missing", missing));
    }
    exams.stream().filter(PolicyPreview.ProviderExam::decides)
        .forEach(one -> golden.saveExam(one.exam()));
    Optional<Integer> active = policies.activeVersion();
    List<PolicyDiff.Change> diff = PolicyDiff.between(record,
        active.flatMap(policies::find));
    return new PolicyPreview(version, record.corpus().goldenVersion(), active.orElse(null), diff,
        exams, exams.stream().filter(PolicyPreview.ProviderExam::decides)
            .allMatch(one -> one.exam().meetsTarget()));
  }

  static String classifierFingerprint(ProviderConfig config) {
    return config.identityFingerprint();
  }

  // Las respuestas por referencia de caso, o vacío si falta alguna.
  private Optional<Map<String, ClassificationResult>> answersOf(
      List<CorpusCase> cases, ProviderConfig config) {
    Map<String, StoredProviderResponse> stored = stored(cases, config);
    Map<String, ClassificationResult> byCase = new HashMap<>();
    for (CorpusCase one : cases) {
      StoredProviderResponse found = stored.get(CorpusRequests.hashOf(one));
      if (found == null) {
        return Optional.empty();
      }
      byCase.put(one.caseRef(), found.result());
    }
    return Optional.of(byCase);
  }

  private int found(List<CorpusCase> cases, ProviderConfig config) {
    Map<String, StoredProviderResponse> stored = stored(cases, config);
    return (int) cases.stream().filter(one -> stored.containsKey(CorpusRequests.hashOf(one))).count();
  }

  private Map<String, StoredProviderResponse> stored(List<CorpusCase> cases, ProviderConfig config) {
    return responses.findAll(cases.stream().map(CorpusRequests::hashOf).toList(), config);
  }
}

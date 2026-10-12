package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyCalibration;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.StoredProviderResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Calibra la política con las respuestas guardadas del set de calibración
 * (MOD-H10b). No llama a ningún proveedor y nunca calibra con datos parciales.
 * Solo pide los casos de calibración: el golden es del examen. */
@Service
public class ModerationPolicyCalibrationService {

  /** Casos del corpus. */
  private final ModerationCorpusPort corpus;
  /** Respuestas guardadas. */
  private final ModerationProviderResponsePort responses;
  /** Proveedores habilitados. */
  private final ModerationProvidersPort providers;
  /** Calibrador contra la política vigente. */
  private final ModerationSeverityCalibrationService calibration;

  /** @param corpusParam casos del corpus
   * @param responsesParam respuestas guardadas
   * @param providersParam proveedores habilitados
   * @param calibrationParam calibrador contra la política vigente */
  public ModerationPolicyCalibrationService(
      ModerationCorpusPort corpusParam,
      ModerationProviderResponsePort responsesParam,
      ModerationProvidersPort providersParam,
      ModerationSeverityCalibrationService calibrationParam) {
    this.corpus = corpusParam;
    this.responses = responsesParam;
    this.providers = providersParam;
    this.calibration = calibrationParam;
  }

  /** @return por proveedor, lo recomendado y cómo bloquea con eso
   * @throws PolicyRuleViolation si no hay proveedores o falta alguna respuesta */
  @Transactional(readOnly = true)
  public PolicyCalibration calibrate() {
    List<ModerationClassifierPort> enabled = providers.cacheable();
    if (enabled.isEmpty()) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.INVALID, "provider_not_enabled",
          "No hay proveedores habilitados para calibrar");
    }
    List<CorpusCase> cases = corpus.all(CorpusDataset.CALIBRATION);
    Map<String, Map<String, ClassificationResult>> answers = new HashMap<>();
    Map<String, Object> missing = new HashMap<>();
    for (ModerationClassifierPort classifier : enabled) {
      ProviderConfig config = classifier.config().orElseThrow();
      Map<String, ClassificationResult> byCase = answersOf(cases, config, missing);
      answers.put(config.provider(), byCase);
    }
    if (!missing.isEmpty()) {
      throw new PolicyRuleViolation(PolicyRuleViolation.Kind.CONFLICT, "responses_missing",
          "Faltan respuestas guardadas para calibrar", Map.of("missing", missing));
    }
    List<SeverityCalibrationCase> labelled = cases.stream()
        .map(one -> new SeverityCalibrationCase(one.caseRef(), one.label().severity())).toList();
    List<PolicyCalibration.Provider> result = new ArrayList<>();
    for (ModerationClassifierPort classifier : enabled) {
      String provider = classifier.config().orElseThrow().provider();
      result.add(report(calibration.calibrate(provider, labelled, answers.get(provider)),
          calibration));
    }
    return new PolicyCalibration(result);
  }

  private Map<String, ClassificationResult> answersOf(
      List<CorpusCase> cases, ProviderConfig config, Map<String, Object> missing) {
    Map<String, String> hashByCase = new HashMap<>();
    cases.forEach(one -> hashByCase.put(one.caseRef(), CorpusRequests.hashOf(one)));
    Map<String, StoredProviderResponse> stored =
        responses.findAll(hashByCase.values(), config);
    Map<String, ClassificationResult> byCase = new HashMap<>();
    hashByCase.forEach((caseRef, hash) -> {
      StoredProviderResponse found = stored.get(hash);
      if (found != null) {
        byCase.put(caseRef, found.result());
      }
    });
    int absent = cases.size() - byCase.size();
    if (absent > 0) {
      missing.put(config.provider(), absent);
    }
    return byCase;
  }

  private static PolicyCalibration.Provider report(
      SeverityCalibrationResult result, ModerationSeverityCalibrationService calibration) {
    return new PolicyCalibration.Provider(
        result.provider(),
        new PolicyCalibration.Recommended(
            result.byCategory(), result.thresholds(), result.categories()),
        new PolicyCalibration.Tally(result.chosen().blocked(), result.chosen().blocking(),
            result.chosen().falsePositives()),
        calibration.matchesConfiguration(result));
  }
}

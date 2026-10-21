package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyActivationResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyActivationsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyActivation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

/** Traduce las políticas al cable (severidad LOW/MEDIUM/HIGH, claves en orden). */
public final class ModerationPolicyApiMapper {

  private ModerationPolicyApiMapper() { }

  /** @param request cuerpo del alta
   * @param change motivo y ADMIN
   * @return el pedido de aplicación
   * @throws CodedException 400 si una severidad no es del cable o un
   *     umbral media supera a alta */
  public static CreatePolicyCommand toCommand(
      ModerationPolicyVersionRequest request, ChangeContext change) {
    Map<String, SeverityThresholds> thresholds = new TreeMap<>();
    request.thresholds().forEach((provider, one) -> thresholds.put(provider, threshold(one)));
    Map<String, Map<String, ModerationSeverity>> categories = new TreeMap<>();
    request.providerCategories().forEach((provider, byCategory) -> {
      Map<String, ModerationSeverity> severities = new TreeMap<>();
      byCategory.forEach((category, wire) ->
          severities.put(category, ModerationCorpusApiMapper.severity(wire)));
      categories.put(provider, severities);
    });
    return new CreatePolicyCommand(thresholds, categories, request.categoryMap(), change);
  }

  /** @param record versión guardada
   * @return su forma en el cable */
  public static ModerationPolicyVersionResponse toVersion(PolicyRecord record) {
    return new ModerationPolicyVersionResponse(
        new ModerationPolicyVersionResponse.Identity(record.version(), record.corpus().hash(),
            record.corpus().goldenVersion(), record.origin().parentVersion()),
        wire(record.corpus().policy()),
        sorted(record.policy().thresholds(), ModerationPolicyApiMapper::threshold),
        sorted(record.policy().categories(), ModerationPolicyApiMapper::wire),
        new TreeMap<>(record.corpus().categoryMap()),
        new ModerationPolicyVersionResponse.Origin(record.origin().reason(),
            record.origin().actor(), record.createdAt()));
  }

  /** @param active versión que rige, si hay
   * @param versions versiones, de la más nueva a la más vieja
   * @return el listado */
  public static ModerationPolicyVersionsResponse toVersions(
      Optional<Integer> active, List<PolicyRecord> versions) {
    return new ModerationPolicyVersionsResponse(
        active.orElse(null), versions.stream().map(ModerationPolicyApiMapper::toVersion).toList());
  }

  /** @param activation activación registrada
   * @return su forma en el cable */
  public static ModerationPolicyActivationResponse toActivation(PolicyActivation activation) {
    return new ModerationPolicyActivationResponse(activation.seq(),
        new ModerationPolicyActivationResponse.Change(activation.change().policyVersion(),
            activation.change().previousVersion(), activation.change().action().name()),
        new ModerationPolicyActivationResponse.Provenance(activation.provenance().actor(),
            activation.provenance().reason(), activation.provenance().exceptionReason()),
        activation.createdAt());
  }

  /** @param activations de la más nueva a la más vieja
   * @return el listado */
  public static ModerationPolicyActivationsResponse toActivations(
      List<PolicyActivation> activations) {
    return new ModerationPolicyActivationsResponse(
        activations.stream().map(ModerationPolicyApiMapper::toActivation).toList());
  }

  private static SeverityThresholds threshold(ModerationPolicyVersionRequest.Threshold one) {
    if (one.media() > one.alta()) {
      throw ProblemDetailsFactory.invalidFields(
          "media must not exceed alta",
          List.of(
              ProblemDetailsFactory.validationError(
                  "media", LlmErrorCode.VALIDATION_OUT_OF_RANGE, Map.of("max", one.alta()))));
    }
    return new SeverityThresholds(one.media(), one.alta());
  }

  private static ModerationPolicyVersionRequest.Threshold threshold(SeverityThresholds one) {
    return new ModerationPolicyVersionRequest.Threshold(one.media(), one.alta());
  }

  private static Map<String, String> wire(Map<String, ModerationSeverity> severities) {
    Map<String, String> wire = new TreeMap<>();
    severities.forEach((category, severity) -> wire.put(category, severity.wire()));
    return wire;
  }

  private static <V, W> Map<String, W> sorted(Map<String, V> source, Function<V, W> convert) {
    Map<String, W> sorted = new TreeMap<>();
    source.forEach((key, value) -> sorted.put(key, convert.apply(value)));
    return sorted;
  }
}

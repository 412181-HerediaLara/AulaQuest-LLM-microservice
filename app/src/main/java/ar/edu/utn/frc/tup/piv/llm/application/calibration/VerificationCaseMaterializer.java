package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.Existing;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.VerificationCaseSelector;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Suma al golden set de la calibración que se lanza los casos que el docente
 * resolvió desde la vez anterior (P5): la memoria del curso entra al examen.
 * Respeta el máximo de {@value VerificationCaseSelector#MAX_CASES} casos y la cobertura por nivel. Solo
 * toca un golden set en borrador, y los casos que entraron antes ya están en
 * él, así que siguen en el examen y no se duplican. Una transcripción purgada
 * o una nota que no cubre la rúbrica actual descartan al candidato con un
 * aviso: nunca frenan el lanzamiento. */
@Component
public class VerificationCaseMaterializer {
  /** Logger de los candidatos descartados. */
  private static final Logger LOG = LoggerFactory.getLogger(VerificationCaseMaterializer.class);

  /** Candidatos resueltos por el docente. */
  private final VerificationCandidatesPort candidates;
  /** Golden set y rúbrica de la calibración. */
  private final GoldenSetVerificationCasesPort goldenSets;
  /** Organización de la operación. */
  private final OrganizationScopeContext organizations;

  /** @param candidatesParam candidatos resueltos por el docente
   * @param goldenSetsParam golden set y rúbrica de la calibración
   * @param organizationsParam organización de la operación */
  public VerificationCaseMaterializer(VerificationCandidatesPort candidatesParam,
      GoldenSetVerificationCasesPort goldenSetsParam, OrganizationScopeContext organizationsParam) {
    this.candidates = candidatesParam;
    this.goldenSets = goldenSetsParam;
    this.organizations = organizationsParam;
  }

  /** @param courseId curso de la calibración
   * @param rubricVersionId rúbrica de la calibración
   * @param goldenSetVersionId golden set en borrador al que se suman los casos
   * @return cuántos casos se agregaron */
  public int addResolvedCases(UUID courseId, UUID rubricVersionId, UUID goldenSetVersionId) {
    Optional<List<Existing>> existing = goldenSets.existingIfDraft(goldenSetVersionId);
    if (existing.isEmpty()) {
      return 0;
    }
    UUID organizationId = organizations.organizationForWrite();
    List<RubricDimension> dimensions = goldenSets.dimensions(rubricVersionId);
    Set<UUID> present = existing.get().stream().map(Existing::attemptId)
        .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
    Map<UUID, JsonNode> transcripts = new LinkedHashMap<>();
    List<VerificationCaseSelector.Candidate> usable = new ArrayList<>();
    for (Candidate candidate : candidates.forCourse(organizationId, courseId)) {
      usable(candidate, present, dimensions, organizationId, courseId, transcripts).ifPresent(usable::add);
    }
    var chosen = VerificationCaseSelector.select(
        existing.get().stream().map(Existing::scores).toList(), usable,
        dimensions.stream().map(RubricDimension::anchors).toList());
    chosen.forEach(candidate -> goldenSets.append(
        goldenSetVersionId, transcripts.get(candidate.attemptId()), candidate.scores(), candidate.attemptId()));
    if (!chosen.isEmpty()) {
      LOG.info("La calibración suma {} casos resueltos por el docente [curso={}]", chosen.size(), courseId);
    }
    return chosen.size();
  }

  private Optional<VerificationCaseSelector.Candidate> usable(Candidate candidate, Set<UUID> present,
      List<RubricDimension> dimensions, UUID organizationId, UUID courseId, Map<UUID, JsonNode> transcripts) {
    if (!candidate.transcriptAvailable() || present.contains(candidate.attemptId())) {
      return Optional.empty();
    }
    Map<String, Integer> scores = scoresByRubricKey(candidate.scores(), dimensions);
    if (scores.isEmpty()) {
      LOG.warn("Un caso resuelto no cubre la rúbrica de la calibración y se descarta [curso={}]", courseId);
      return Optional.empty();
    }
    Optional<JsonNode> transcript = candidates.sanitizedTranscript(organizationId, courseId, candidate.attemptId());
    if (transcript.isEmpty() || !transcript.get().isArray() || transcript.get().isEmpty()) {
      LOG.warn("Un caso resuelto perdió su conversación y se descarta [curso={}]", courseId);
      return Optional.empty();
    }
    transcripts.put(candidate.attemptId(), transcript.get());
    return Optional.of(new VerificationCaseSelector.Candidate(candidate.attemptId(), scores));
  }

  // Las claves de la nota salen minúsculas del evaluador; el golden set usa las de la rúbrica.
  private static Map<String, Integer> scoresByRubricKey(Map<String, Integer> scores, List<RubricDimension> dimensions) {
    Map<String, Integer> lowered = new LinkedHashMap<>();
    scores.forEach((key, value) -> lowered.put(key.toLowerCase(java.util.Locale.ROOT), value));
    Map<String, Integer> byKey = new LinkedHashMap<>();
    for (RubricDimension dimension : dimensions) {
      Integer score = lowered.get(dimension.key().toLowerCase(java.util.Locale.ROOT));
      if (score == null) {
        return Map.of();
      }
      byKey.put(dimension.key(), score);
    }
    return byKey;
  }
}

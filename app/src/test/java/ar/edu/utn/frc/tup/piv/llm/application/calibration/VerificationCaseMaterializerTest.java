package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.Existing;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VerificationCaseMaterializerTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final UUID GOLDEN = UUID.randomUUID();
  private static final List<RubricDimension> DIMENSIONS = List.of(new RubricDimension("DESIGN", List.of(20, 50, 80)),
      new RubricDimension("TESTS", List.of(20, 50, 80)));

  private final ObjectMapper mapper = new ObjectMapper();
  private final VerificationCandidatesPort candidates = mock(VerificationCandidatesPort.class);
  private final GoldenSetVerificationCasesPort goldenSets = mock(GoldenSetVerificationCasesPort.class);
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private OrganizationScopeContext.Binding binding;
  private final VerificationCaseMaterializer materializer =
      new VerificationCaseMaterializer(candidates, goldenSets, organizations);
  private final JsonNode transcript = mapper.createArrayNode().add(mapper.createObjectNode().put("role", "user"));

  @BeforeEach
  void bind() {
    binding = organizations.bindOrganization(ORGANIZATION);
    when(goldenSets.dimensions(RUBRIC)).thenReturn(DIMENSIONS);
    when(candidates.sanitizedTranscript(any(), any(), any())).thenReturn(Optional.of(transcript));
  }

  @AfterEach
  void unbind() {
    binding.close();
  }

  private static Candidate resolved(UUID attempt, boolean available, Map<String, Integer> scores) {
    return new Candidate(attempt, UUID.randomUUID(), scores, Instant.now(), available);
  }

  @Test
  void aPublishedGoldenSetIsNeverTouched() {
    when(goldenSets.existingIfDraft(GOLDEN)).thenReturn(Optional.empty());

    assertThat(materializer.addResolvedCases(COURSE, RUBRIC, GOLDEN)).isZero();

    verify(goldenSets, never()).append(any(), any(), any(), any());
    verify(candidates, never()).forCourse(any(), any());
  }

  @Test
  void validCandidatesEnterWithTheRubricKeysAndTheirSanitizedTranscript() {
    UUID attempt = UUID.randomUUID();
    when(goldenSets.existingIfDraft(GOLDEN)).thenReturn(Optional.of(List.of(
        new Existing(Map.of("DESIGN", 50, "TESTS", 50), null))));
    when(candidates.forCourse(ORGANIZATION, COURSE)).thenReturn(List.of(
        resolved(attempt, true, Map.of("design", 70, "tests", 40))));

    assertThat(materializer.addResolvedCases(COURSE, RUBRIC, GOLDEN)).isEqualTo(1);

    verify(goldenSets).append(GOLDEN, transcript, Map.of("DESIGN", 70, "TESTS", 40), attempt);
  }

  @Test
  void aCaseThatAlreadyEnteredBeforeStaysAndIsNotDuplicated() {
    UUID before = UUID.randomUUID();
    when(goldenSets.existingIfDraft(GOLDEN)).thenReturn(Optional.of(List.of(
        new Existing(Map.of("DESIGN", 50, "TESTS", 50), null),
        new Existing(Map.of("DESIGN", 70, "TESTS", 40), before))));
    when(candidates.forCourse(ORGANIZATION, COURSE)).thenReturn(List.of(
        resolved(before, true, Map.of("design", 70, "tests", 40))));

    assertThat(materializer.addResolvedCases(COURSE, RUBRIC, GOLDEN)).isZero();

    verify(goldenSets, never()).append(any(), any(), any(), any());
  }

  @Test
  void aPurgedTranscriptAnInvalidCandidateAndARubricThatDoesNotCoverTheScoreAreDiscarded() {
    UUID purged = UUID.randomUUID();
    UUID stale = UUID.randomUUID();
    UUID unavailable = UUID.randomUUID();
    when(goldenSets.existingIfDraft(GOLDEN)).thenReturn(Optional.of(List.of()));
    when(candidates.forCourse(ORGANIZATION, COURSE)).thenReturn(List.of(
        resolved(unavailable, false, Map.of("design", 70, "tests", 40)),
        resolved(stale, true, Map.of("design", 70)),
        resolved(purged, true, Map.of("design", 70, "tests", 40))));
    when(candidates.sanitizedTranscript(ORGANIZATION, COURSE, purged)).thenReturn(Optional.empty());

    assertThat(materializer.addResolvedCases(COURSE, RUBRIC, GOLDEN)).isZero();

    verify(goldenSets, never()).append(any(), any(), any(), any());
  }

  @Test
  void neverMoreThanTwelveCasesInTotal() {
    var existing = new java.util.ArrayList<Existing>();
    for (int i = 0; i < 11; i++) {
      existing.add(new Existing(Map.of("DESIGN", 20 + 30 * (i % 3), "TESTS", 20 + 30 * (i % 3)), null));
    }
    when(goldenSets.existingIfDraft(GOLDEN)).thenReturn(Optional.of(existing));
    when(candidates.forCourse(ORGANIZATION, COURSE)).thenReturn(List.of(
        resolved(UUID.randomUUID(), true, Map.of("design", 50, "tests", 50)),
        resolved(UUID.randomUUID(), true, Map.of("design", 52, "tests", 52))));

    assertThat(materializer.addResolvedCases(COURSE, RUBRIC, GOLDEN)).isEqualTo(1);
  }
}

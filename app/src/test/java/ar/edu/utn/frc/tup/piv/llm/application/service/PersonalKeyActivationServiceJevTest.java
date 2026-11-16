package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.CandidateKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

class PersonalKeyActivationServiceJevTest {
  private static final PersonalKeyActivationService.Options ACCEPT =
      PersonalKeyActivationService.Options.accepting("v2");

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final String JEV_MODEL_ID = "typesafe/jev-1.13";
  private static final Instant NOW = Instant.parse("2026-10-25T12:00:00Z");

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final CourseModelAssignmentPort models = mock(CourseModelAssignmentPort.class);
  private final ProviderAvailabilityPort providers = mock(ProviderAvailabilityPort.class);
  private final PersonalKeyActivationService service =
      new PersonalKeyActivationService(activations, models, providers, sameOrganization(), new PersonalKeyTerms(""), Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void setUp() {
    when(providers.isInstalled("openai-compatible")).thenReturn(true);
  }

  @Test
  void jevAllowedInModeratorWithoutRecommendedModels() {
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate("decision", JEV_MODEL_ID)));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.MODERATOR), eq(TEACHER)))
        .thenReturn(Optional.of(activation(PersonalKeyUse.MODERATOR)));

    var entry = service.activate(COURSE, PersonalKeyUse.MODERATOR, DEPLOYMENT, TEACHER, ACCEPT);

    assertThat(entry.use()).isEqualTo(PersonalKeyUse.MODERATOR);
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.MODERATOR), eq(DEPLOYMENT), any());
  }

  @Test
  void legacyJevWithChatKindAllowedInModeratorWithoutRecommendedModels() {
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate("chat", JEV_MODEL_ID)));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.MODERATOR), eq(TEACHER)))
        .thenReturn(Optional.of(activation(PersonalKeyUse.MODERATOR)));

    var entry = service.activate(COURSE, PersonalKeyUse.MODERATOR, DEPLOYMENT, TEACHER, ACCEPT);

    assertThat(entry.use()).isEqualTo(PersonalKeyUse.MODERATOR);
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.MODERATOR), eq(DEPLOYMENT), any());
  }

  @ParameterizedTest
  @EnumSource(value = PersonalKeyUse.class, names = {
      "GENERATOR", "TUTOR", "AUTHORING", "PRACTICAL_GRADER",
      "OPEN_ANSWER_GRADER", "AGENT", "EVALUATOR"
  })
  void jevRejectedInOtherSevenPersonalKeyUses(PersonalKeyUse use) {
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate("decision", JEV_MODEL_ID)));

    assertThatThrownBy(() -> service.activate(COURSE, use, DEPLOYMENT, TEACHER, ACCEPT))
        .satisfies(error -> {
          var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
              HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", use.name(), "expectedKind", "chat"));
          assertThat(coded.getMessage())
              .isEqualTo("La key personal solo admite Jev en el clasificador del tutor");
        });

    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  private static Candidate candidate(String kind, String modelId) {
    return new Candidate(DEPLOYMENT, true, new CandidateKey(CREDENTIAL, null, TEACHER), kind,
        "openai-compatible", modelId);
  }

  private static Activation activation(PersonalKeyUse use) {
    return new Activation(TEACHER, COURSE, use, new Model(new ModelDeploymentSummary(DEPLOYMENT, "openai-compatible",
        JEV_MODEL_ID, "1", "ENABLED"), false, CREDENTIAL, "Mi OpenRouter", "ACTIVE", TEACHER), NOW);
  }

  private static PersonalKeyOrganization sameOrganization() {
    var organization = mock(PersonalKeyOrganization.class);
    when(organization.credentialInCourseOrganization(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenReturn(true);
    return organization;
  }
}

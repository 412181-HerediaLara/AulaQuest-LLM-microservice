package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.CandidateKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

class CourseModelAssignmentServiceJevTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final String JEV_MODEL_ID = "typesafe/jev-1.13";

  private final CourseModelAssignmentPort courses = mock(CourseModelAssignmentPort.class);
  private final ModelCandidateChainPort global = mock(ModelCandidateChainPort.class);
  private final ProviderAvailabilityPort providers = key -> true;
  private final CourseModelAssignmentService service =
      new CourseModelAssignmentService(courses, global, providers);

  @Test
  void jevAllowedAsCourseModerator() {
    UUID jevId = UUID.randomUUID();
    Candidate jevCandidate = new Candidate(jevId, true,
        new CandidateKey(UUID.randomUUID(), null, null), "decision", "openai-compatible", JEV_MODEL_ID);
    when(courses.candidates(List.of(jevId))).thenReturn(List.of(jevCandidate));

    var view = service.assign(COURSE, ModelFunction.MODERATOR, List.of(jevId), ACTOR);

    assertThat(view.source()).isEqualTo("COURSE");
    assertThat(view.principal()).isEqualTo(jevId);
    verify(courses).replace(eq(COURSE), eq("moderator"),
        eq(new Assignment(jevId, List.of(), "ACTIVE")), eq(ACTOR));
  }

  @Test
  void legacyJevWithChatKindAllowedAsCourseModerator() {
    UUID jevId = UUID.randomUUID();
    Candidate jevCandidate = new Candidate(jevId, true,
        new CandidateKey(UUID.randomUUID(), null, null), "chat", "openai-compatible", JEV_MODEL_ID);
    when(courses.candidates(List.of(jevId))).thenReturn(List.of(jevCandidate));

    var view = service.assign(COURSE, ModelFunction.MODERATOR, List.of(jevId), ACTOR);

    assertThat(view.source()).isEqualTo("COURSE");
    assertThat(view.principal()).isEqualTo(jevId);
    verify(courses).replace(eq(COURSE), eq("moderator"), any(), eq(ACTOR));
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = {
      "TUTOR", "EVALUATOR", "GENERATOR", "AUTHORING", "PRACTICAL_GRADER",
      "OPEN_ANSWER_GRADER", "AGENT", "EMBEDDING"
  })
  void jevRejectedInOtherCourseFunctions(ModelFunction function) {
    UUID jevId = UUID.randomUUID();
    Candidate jevCandidate = new Candidate(jevId, true,
        new CandidateKey(UUID.randomUUID(), null, null), "decision", "openai-compatible", JEV_MODEL_ID);
    when(courses.candidates(List.of(jevId))).thenReturn(List.of(jevCandidate));

    if (function == ModelFunction.EMBEDDING) {
      assertThatThrownBy(() -> service.assign(COURSE, function, List.of(jevId), ACTOR))
          .satisfies(error -> {
            var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
                HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", function.name(), "expectedKind", "embedding"));
            assertThat(coded.getMessage()).isEqualTo("Embeddings solo admite modelos de embeddings");
          });
    } else {
      assertThatThrownBy(() -> service.assign(COURSE, function, List.of(jevId), ACTOR))
          .satisfies(error -> {
            var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
                HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", function.name(), "expectedKind", "chat"));
            assertThat(coded.getMessage())
                .isEqualTo("Jev es un modelo de decisiones: solo sirve para el clasificador del tutor"
                    + " y la moderación del chat");
          });
    }
  }
}

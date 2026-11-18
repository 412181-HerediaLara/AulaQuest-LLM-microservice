package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotCourseRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.SessionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El estado de cada caso muestra cómo se generó, solo cuando se midió. */
class CopilotViewsGenerationTest {

  private static final Instant NOW = Instant.parse("2026-11-17T12:00:00Z");

  @Test
  void theViewCarriesTheGenerationOfEachCaseAndNullWhenItWasNotMeasured() {
    ObjectNode bundle = new ObjectMapper().createObjectNode();
    var golden = bundle.putArray("golden_cases");
    golden.addObject();
    golden.addObject();
    var meta = new CopilotDraftMeta(List.of(
        new CaseStatus(0, ReviewStatus.TO_REVIEW, RehearsalState.NONE, null,
            new ProposedGoldenCase.Generation(3, true)),
        CaseStatus.initial(1)), CopilotDraftMeta.SkillsDecision.PENDING, false, false, List.of());
    var session = new CopilotSession(UUID.randomUUID(), TestOrganization.ID, UUID.randomUUID(), null,
        UUID.randomUUID(), CopilotStage.CASES, bundle, CopilotDraftJson.toJson(meta, null, List.of()), 1, 1, NOW, NOW,
        NOW.plusSeconds(60));

    var view = CopilotViews.session(new SessionSnapshot(session, List.of(), null));

    assertThat(view.caseStatus().get(0).generation())
        .isEqualTo(new CopilotViews.GenerationView(3, true));
    assertThat(view.caseStatus().get(1).generation()).isNull();
  }

  @Test
  void theViewExposesTheInheritDecisionOfAChallengeSession() {
    ObjectNode bundle = new ObjectMapper().createObjectNode();
    bundle.putArray("golden_cases");
    var meta = new CopilotDraftMeta(List.of(), CopilotDraftMeta.SkillsDecision.INHERIT, false, false, List.of());
    var session = new CopilotSession(UUID.randomUUID(), TestOrganization.ID, UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), CopilotStage.SKILLS, bundle, CopilotDraftJson.toJson(meta, null, List.of()), 1, 1, NOW,
        NOW, NOW.plusSeconds(60));

    var view = CopilotViews.session(new SessionSnapshot(session, List.of(), null));

    assertThat(view.skillsDecision()).isEqualTo("INHERIT");
  }

  @Test
  void aChallengeSessionExposesItsRubricModeAndTheCourseAndFrozenState() throws Exception {
    ObjectNode bundle = new ObjectMapper().createObjectNode();
    bundle.putArray("golden_cases");
    var meta = new CopilotDraftMeta(List.of(), CopilotDraftMeta.SkillsDecision.INHERIT, false, false, List.of());
    var session = new CopilotSession(UUID.randomUUID(), TestOrganization.ID, UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), CopilotStage.SCOPE, bundle, CopilotDraftJson.toJson(meta, null, List.of()), 1, 1, NOW,
        NOW, NOW.plusSeconds(60));

    var view = CopilotViews.session(new SessionSnapshot(session, List.of(), null,
        new CopilotCourseRubric.ChallengeStatus(true, true)));
    var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(view));

    assertThat(view.ownRubric()).isFalse();
    assertThat(view.courseCalibrationActive()).isTrue();
    assertThat(view.challengeFrozen()).isTrue();
    assertThat(json.path("own_rubric").asBoolean(true)).isFalse();
    assertThat(json.path("course_calibration_active").asBoolean()).isTrue();
    assertThat(json.path("challenge_frozen").asBoolean()).isTrue();
  }

  @Test
  void aCourseSessionOmitsTheChallengeFields() throws Exception {
    ObjectNode bundle = new ObjectMapper().createObjectNode();
    bundle.putArray("golden_cases");
    var session = new CopilotSession(UUID.randomUUID(), TestOrganization.ID, UUID.randomUUID(), null,
        UUID.randomUUID(), CopilotStage.SCOPE, bundle,
        CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of()), 1, 1, NOW, NOW, NOW.plusSeconds(60));

    var view = CopilotViews.session(new SessionSnapshot(session, List.of(), null));
    var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(view));

    assertThat(view.ownRubric()).isNull();
    assertThat(json.has("own_rubric")).isFalse();
    assertThat(json.has("course_calibration_active")).isFalse();
    assertThat(json.has("challenge_frozen")).isFalse();
  }
}

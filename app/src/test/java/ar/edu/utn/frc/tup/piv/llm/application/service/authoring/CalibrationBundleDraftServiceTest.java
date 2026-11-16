package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Reglas del borrador desde un bundle que no dependen de la base: replay, validación previa y claves de skill. */
class CalibrationBundleDraftServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final CourseRubricPackService packs = mock(CourseRubricPackService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final BundlePromptApprover prompts = mock(BundlePromptApprover.class);
  private final CalibrationDraftService calibrations = mock(CalibrationDraftService.class);
  private final RubricConfirmationLookupPort confirmations = mock(RubricConfirmationLookupPort.class);
  private final SkillManagementUseCase skills = mock(SkillManagementUseCase.class);
  private final SkillVersionPort skillVersions = mock(SkillVersionPort.class);
  private final CalibrationBundleDraftService service = new CalibrationBundleDraftService(packs, goldenSets, prompts,
      calibrations, confirmations, new BundleSkillSupport(skills, skillVersions));

  @Test
  void theSameKeyReturnsTheDraftCreatedBeforeWithoutCreatingAnything() {
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID skill = UUID.randomUUID();
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.getResourceSelection(DRAFT, ACTOR))
        .thenReturn(new ResourceSelection(rubric, golden, null, List.of(skill)));

    var created = service.create(COURSE, KEY, BundleFixtures.bundle(3), ACTOR);

    assertThat(created.draftId()).isEqualTo(DRAFT);
    assertThat(created.rubricVersionId()).isEqualTo(rubric);
    assertThat(created.goldenSetVersionId()).isEqualTo(golden);
    assertThat(created.skillVersionIds()).containsExactly(skill);
    assertThat(created.warnings()).isEmpty();
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void theSameKeyWithAnotherBodyIsAConflictAndCreatesNothing() {
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.findCreationRequestHash(COURSE, KEY, ACTOR)).thenReturn(Optional.of("huella-del-otro-cuerpo"));

    assertThatThrownBy(() -> service.create(COURSE, KEY, BundleFixtures.bundle(3), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void theSameKeyWithTheSameBodyReplaysTheDraft() {
    ObjectNode bundle = BundleFixtures.bundle(3);
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.of(DRAFT));
    when(calibrations.findCreationRequestHash(COURSE, KEY, ACTOR))
        .thenReturn(Optional.of(CalibrationBundleDraftService.requestHash(bundle)));
    when(calibrations.getResourceSelection(DRAFT, ACTOR))
        .thenReturn(new ResourceSelection(rubric, golden, null, List.of()));

    assertThat(service.create(COURSE, KEY, bundle, ACTOR).draftId()).isEqualTo(DRAFT);
  }

  @Test
  void theRequestHashChangesWithTheBody() {
    ObjectNode bundle = BundleFixtures.bundle(3);
    ObjectNode other = BundleFixtures.bundle(3);
    other.put("schema_version", 1);
    other.put("rubric_name_extra", "x");

    assertThat(CalibrationBundleDraftService.requestHash(bundle)).hasSize(64)
        .isEqualTo(CalibrationBundleDraftService.requestHash(BundleFixtures.bundle(3)))
        .isNotEqualTo(CalibrationBundleDraftService.requestHash(other));
  }

  @Test
  void anInvalidBundleIsRejectedBeforeTouchingAnyStore() {
    ObjectNode broken = BundleFixtures.bundle(3);
    broken.put("schema_version", 9);
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.create(COURSE, KEY, broken, ACTOR))
        .isInstanceOf(InvalidRubricBundleException.class);
    verifyNoInteractions(packs, goldenSets, prompts, skills, skillVersions);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void aCatalogSkillWithoutAPublishedVersionStopsTheBundleBeforeAnythingIsSaved() {
    JsonNode bundle = v2WithSkills("{\"key\":\"no-publicada\"}");
    when(calibrations.findIdByCreationKey(COURSE, KEY, ACTOR)).thenReturn(Optional.empty());
    when(skillVersions.findVersions("no-publicada")).thenReturn(List.of());

    assertThatThrownBy(() -> service.create(COURSE, KEY, bundle, ACTOR))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(packs, goldenSets, prompts, skills);
    verify(calibrations, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void inlineSkillKeysAreReadableSlugsWithASuffixAndStayInsideTheLimit() {
    String key = CalibrationBundleDraftService.inlineKey("Tono del tutor — ¡Ñandú! ética de muy largo nombre que sigue");

    assertThat(key).matches("[a-z0-9-]{1,60}");
    assertThat(key).startsWith("tono-del-tutor");
    assertThat(key).matches(".*-[0-9a-f]{8}");
    assertThat(CalibrationBundleDraftService.inlineKey("¡¡¡")).startsWith("skill-");
  }

  private static JsonNode v2WithSkills(String skillJson) {
    try {
      ObjectNode root = (ObjectNode) new com.fasterxml.jackson.databind.ObjectMapper()
          .readTree(CalibrationBundleDraftServiceTest.class.getResourceAsStream("/bundle/rubric-bundle-v2-course.json"));
      var dimensions = (com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions");
      JsonNode levels = dimensions.get(0).get("levels");
      dimensions.forEach(d -> {
        if (!d.has("levels")) {
          ((ObjectNode) d).set("levels", levels);
        }
      });
      root.set("skills", new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode()
          .add(BundleFixtures.read(skillJson)));
      return root;
    } catch (java.io.IOException unreadable) {
      throw new IllegalStateException(unreadable);
    }
  }
}

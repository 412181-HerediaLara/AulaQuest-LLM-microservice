package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorSkillsController.EvaluatorSkillResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorSkillsController.UnknownSkillKeyException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorSkillsController.UpdateCourseSkillsRequest;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.CourseSkillView;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorSkillsController.CloneSkillRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.EvaluatorSkillsController.SkillContentResponse;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillsService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import org.springframework.web.server.ResponseStatusException;

class EvaluatorSkillsControllerTest {

  private EvaluatorSkillCatalogRepository repository;
  private EvaluatorSkillsService skillsService;
  private GoldenSetAuthorization authorization;
  private CalibrationResourceAuthorization resourceAuthorization;
  private CourseAuthorization courseAuthorization;
  private EvaluatorSkillsController controller;

  private final HttpHeaders headers = new HttpHeaders();
  private final CallerIdentity actor =
      new CallerIdentity("workbench", UUID.randomUUID(), null, null);

  @BeforeEach
  void setUp() {
    repository = mock(EvaluatorSkillCatalogRepository.class);
    skillsService = mock(EvaluatorSkillsService.class);
    authorization = mock(GoldenSetAuthorization.class);
    resourceAuthorization = mock(CalibrationResourceAuthorization.class);
    courseAuthorization = mock(CourseAuthorization.class);
    controller =
        new EvaluatorSkillsController(
            repository, skillsService, authorization, courseAuthorization, resourceAuthorization);
  }

  @Test
  void listCatalog_requiresAuthAndReturnsSkills() {
    when(authorization.require()).thenReturn(actor);
    when(repository.listCatalog())
        .thenReturn(
            List.of(
                skill("rubric-alignment", "Alineación", "Desc", "PROMPT", "Inst"),
                skill("code-syntax", "Sintaxis", "Desc2", "TOOL", "Inst2")));

    List<EvaluatorSkillResponse> catalog = controller.listCatalog();

    assertThat(catalog).hasSize(2);
    assertThat(catalog.get(0).skillKey()).isEqualTo("rubric-alignment");
    // Sin curso no hay activación: no existen defaults, así que nada figura como activo.
    assertThat(catalog.get(0).isActive()).isFalse();
    assertThat(catalog.get(1).skillKey()).isEqualTo("code-syntax");
    assertThat(catalog.get(1).isActive()).isFalse();
    verify(authorization).require();
  }

  @Test
  void listCourseSkills_authorizesTeacherAndReturnsSkillsWithStatus() {
    UUID courseId = UUID.randomUUID();
    when(authorization.require()).thenReturn(actor);
    when(repository.findCourseSkills(courseId))
        .thenReturn(
            List.of(
                courseView("rubric-alignment", "Alineación", "Desc", "PROMPT", "Inst", true),
                courseView("code-syntax", "Sintaxis", "Desc2", "TOOL", "Inst2", false)));

    List<EvaluatorSkillResponse> skills = controller.listCourseSkills(courseId);

    assertThat(skills).hasSize(2);
    assertThat(skills.get(0).skillKey()).isEqualTo("rubric-alignment");
    assertThat(skills.get(0).isActive()).isTrue();
    assertThat(skills.get(1).skillKey()).isEqualTo("code-syntax");
    assertThat(skills.get(1).isActive()).isFalse();
    verify(authorization).require();
    verify(courseAuthorization).requireCourseTeacher(courseId, actor);
  }

  @Test
  void updateCourseSkills_authorizesTeacherAndUpdatesSkills() {
    UUID courseId = UUID.randomUUID();
    when(authorization.isHumanCaller()).thenReturn(true);
    when(authorization.requirePermittedUser()).thenReturn(actor);
    List<String> activeKeys = List.of("rubric-alignment");
    when(repository.allKeysExist(activeKeys, actor.delegatedUserId())).thenReturn(true);
    when(repository.findCourseSkills(courseId))
        .thenReturn(
            List.of(
                courseView("rubric-alignment", "Alineación", "Desc", "PROMPT", "Inst", true)));

    when(skillsService.replaceCourseSkills(courseId, activeKeys, actor.delegatedUserId()))
        .thenReturn(new EvaluatorSkillsService.SkillsChange(true, true));

    UpdateCourseSkillsRequest request = new UpdateCourseSkillsRequest(activeKeys);
    var entity = controller.updateCourseSkills(courseId, request);
    List<EvaluatorSkillResponse> response = entity.getBody();

    assertThat(response).hasSize(1);
    assertThat(response.get(0).skillKey()).isEqualTo("rubric-alignment");
    assertThat(response.get(0).isActive()).isTrue();
    // El cuerpo no cambia; el aviso de recalibrar viaja en el encabezado.
    assertThat(entity.getHeaders().getFirst("X-Recalibration-Required")).isEqualTo("true");
    verify(skillsService).replaceCourseSkills(courseId, activeKeys, actor.delegatedUserId());
    verify(resourceAuthorization).requireCourseMutation(courseId, actor);
  }

  @Test
  void updateCourseSkills_throwsUnknownSkillKeyExceptionWhenKeyDoesNotExist() {
    UUID courseId = UUID.randomUUID();
    when(authorization.isHumanCaller()).thenReturn(true);
    when(authorization.requirePermittedUser()).thenReturn(actor);
    List<String> activeKeys = List.of("invalid-skill-key");
    when(repository.allKeysExist(activeKeys, actor.delegatedUserId())).thenReturn(false);

    UpdateCourseSkillsRequest request = new UpdateCourseSkillsRequest(activeKeys);

    assertThatThrownBy(() -> controller.updateCourseSkills(courseId, request))
        .isInstanceOf(UnknownSkillKeyException.class)
        .hasMessageContaining("UNKNOWN_SKILL_KEY");
  }

  @Test
  void accessDenied_throwsForbiddenWhenNotAuthorized() {
    UUID courseId = UUID.randomUUID();
    when(authorization.require())
        .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "No autorizado"));

    assertThatThrownBy(() -> controller.listCatalog())
        .isInstanceOf(ResponseStatusException.class)
        .matches(e -> ((ResponseStatusException) e).getStatusCode() == HttpStatus.FORBIDDEN);

    assertThatThrownBy(() -> controller.listCourseSkills(courseId))
        .isInstanceOf(ResponseStatusException.class)
        .matches(e -> ((ResponseStatusException) e).getStatusCode() == HttpStatus.FORBIDDEN);
  }

  @Test
  void accessDenied_throwsForbiddenWhenNotTeacher() {
    UUID courseId = UUID.randomUUID();
    when(authorization.require()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "No es docente"))
        .when(courseAuthorization)
        .requireCourseTeacher(courseId, actor);

    assertThatThrownBy(() -> controller.listCourseSkills(courseId))
        .isInstanceOf(ResponseStatusException.class)
        .matches(e -> ((ResponseStatusException) e).getStatusCode() == HttpStatus.FORBIDDEN);
  }

  @Test
  void getSkillContent_returnsInstructionWhenAuthorized() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    EvaluatorSkill skill = skill("k1", "N1", "D1", "PROMPT", "inst-1");
    when(repository.findByKey("k1")).thenReturn(Optional.of(skill));
    when(repository.getSystemInstruction("k1", actor.delegatedUserId()))
        .thenReturn(Optional.of("inst-1"));

    SkillContentResponse content = controller.getSkillContent("k1");

    assertThat(content.skillKey()).isEqualTo("k1");
    assertThat(content.systemInstruction()).isEqualTo("inst-1");
  }

  @Test
  void getSkillContent_distinguishesMissingSkillFromUnauthorizedPrivateSkill() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(repository.findByKey("unknown")).thenReturn(Optional.empty());
    when(repository.findByKey("priv")).thenReturn(Optional.of(new EvaluatorSkill(
        "priv", "Priv", "D", "PROMPT", "inst", UUID.randomUUID(), 1, "PRIVATE",
        "AVAILABLE", null, null, 0, null, null, false)));

    var unknown = catchThrowable(() -> controller.getSkillContent("unknown"));
    var privateSkill = catchThrowable(() -> controller.getSkillContent("priv"));

    assertThat(unknown).isInstanceOf(CodedException.class);
    assertThat(privateSkill).isInstanceOf(CodedException.class);
    assertThat(LlmErrorCode.statusOf((CodedException) unknown)).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(LlmErrorCode.statusOf((CodedException) privateSkill)).isEqualTo(HttpStatus.FORBIDDEN);
  }

  @Test
  void getSkillContent_throwsForbiddenWhenUserNotAuthorizedForPrivateSkill() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    EvaluatorSkill skill = skill("priv", "Priv", "D", "PROMPT", "inst");
    when(repository.findByKey("priv")).thenReturn(Optional.of(skill));
    when(repository.getSystemInstruction("priv", actor.delegatedUserId())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.getSkillContent("priv"))
        .isInstanceOf(CodedException.class)
        .matches(e -> LlmErrorCode.statusOf((CodedException) e) == HttpStatus.FORBIDDEN);
  }

  @Test
  void cloneSkill_createsPrivateCloneForAuthorizedTeacher() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    EvaluatorSkill base = skill("base", "Base", "Desc", "PROMPT", "inst");
    when(repository.findByKey("base")).thenReturn(Optional.of(base));
    EvaluatorSkill clone = skill("custom-1", "Custom", "Desc", "PROMPT", "inst");
    when(repository.cloneSkill("base", "custom-1", "Custom", actor.delegatedUserId()))
        .thenReturn(clone);

    EvaluatorSkillResponse response =
        controller.cloneSkill("base", new CloneSkillRequest("custom-1", "Custom"));

    assertThat(response.skillKey()).isEqualTo("custom-1");
  }

  @Test
  void cloneSkill_validatesInput() {
    when(authorization.requirePermittedUser()).thenReturn(actor);

    assertThatThrownBy(() -> controller.cloneSkill("base", new CloneSkillRequest("", "Name")))
        .isInstanceOf(CodedException.class)
        .matches(e -> LlmErrorCode.statusOf((CodedException) e) == HttpStatus.UNPROCESSABLE_ENTITY);

    assertThatThrownBy(() -> controller.cloneSkill("base", new CloneSkillRequest(null, "Name")))
        .isInstanceOf(CodedException.class)
        .matches(e -> LlmErrorCode.statusOf((CodedException) e) == HttpStatus.UNPROCESSABLE_ENTITY);
  }

  @Test
  void favoriteEndpoints_handleFavoriteFlow() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(repository.findByKey("k1")).thenReturn(Optional.of(skill("k1", "N1", "D", "T", "I")));

    controller.addFavorite("k1");
    verify(repository).addFavorite(actor.delegatedUserId(), "k1", 1);

    controller.removeFavorite("k1");
    verify(repository).removeFavorite(actor.delegatedUserId(), "k1");

    when(repository.findFavorites(actor.delegatedUserId()))
        .thenReturn(List.of(new EvaluatorSkillCatalogRepository.SkillFavoriteView(
            actor.delegatedUserId(), "k1", 1, "N1", "D", 1, true, true)));

    var favs = controller.listFavorites();
    assertThat(favs).hasSize(1);
    assertThat(favs.get(0).skillKey()).isEqualTo("k1");
  }

  @Test
  void addFavorite_allowsExistingPrivateSkillOwnedByAnotherUser() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    UUID otherAuthor = UUID.randomUUID();
    when(repository.findByKey("private")).thenReturn(Optional.of(new EvaluatorSkill(
        "private", "Private", "D", "T", "I", otherAuthor, 1, "PRIVATE",
        "AVAILABLE", null, null, 0, null, null, false)));

    controller.addFavorite("private");

    verify(repository).addFavorite(actor.delegatedUserId(), "private", 1);
  }

  @Test
  void addFavorite_allowsPrivateSkillOwnedByCaller() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(repository.findByKey("own-private")).thenReturn(Optional.of(new EvaluatorSkill(
        "own-private", "Private", "D", "T", "I", actor.delegatedUserId(), 2, "PRIVATE",
        "AVAILABLE", null, null, 0, null, null, false)));

    controller.addFavorite("own-private");

    verify(repository).addFavorite(actor.delegatedUserId(), "own-private", 2);
  }

  @Test
  void listAvailableTags_returnsTagsFromRepository() {
    when(authorization.requirePermittedUser()).thenReturn(actor);
    when(repository.listAvailableTags(actor.delegatedUserId())).thenReturn(List.of("rubric", "code"));

    List<String> tags = controller.listTags();
    assertThat(tags).containsExactly("rubric", "code");
  }

  private static EvaluatorSkill skill(String key, String name, String desc, String tool, String inst) {
    return new EvaluatorSkill(key, name, desc, tool, inst, null, 1, "PUBLIC", "AVAILABLE", null, "", 0,
        null, null, false);
  }

  private static CourseSkillView courseView(String key, String name, String desc, String tool, String inst,
      boolean active) {
    return new CourseSkillView(key, name, desc, tool, inst, active, null, 1, "PUBLIC", "AVAILABLE", null,
        "", 0);
  }
}

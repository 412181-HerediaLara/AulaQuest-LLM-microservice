package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.EligibleInteractionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EligibleInteractionsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;

class EligibleInteractionsControllerCoverageTest {
  private final HttpHeaders headers = new HttpHeaders();
  private final CallerIdentity actor =
      new CallerIdentity("workbench", UUID.randomUUID(), null, null);

  @Test
  void servesTheHumanTeacherWithTheHumanRuleAndTheRealCourseRoles() {
    var service = mock(EligibleInteractionsService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new EligibleInteractionsController(service, auth, courses);
    UUID courseId = UUID.randomUUID();
    when(auth.isHumanCaller()).thenReturn(true);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);
    when(service.listEligible(courseId)).thenReturn(List.of());

    controller.list(courseId);

    verify(auth).requirePermittedUserOrService();
    verify(auth, never()).require();
    verify(courses).requireCourseTeacher(courseId, actor);
  }

  @Test
  void includesTheServiceSummariesInThePage() {
    var service = mock(EligibleInteractionsService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new EligibleInteractionsController(service, auth, courses);
    UUID courseId = UUID.randomUUID();
    when(auth.require()).thenReturn(actor);
    var summary =
        new EligibleInteractionsService.EligibleInteractionSummary(
            UUID.randomUUID(), "preview", "ch-x", "Tema");
    when(service.listEligible(courseId)).thenReturn(List.of(summary));

    var page = controller.list(courseId);

    assertThat(page.items()).containsExactly(EligibleInteractionResponse.from(summary));
  }

  // El preview devuelve un JsonNode armado en application/ (fuera de la Propiedad de esta unidad);
  // se fija solo la forma de nivel superior, cuyas claves ya son snake_case o la propiedad congelada
  // challengeContext. El contenido anidado es dato y no lo fija esta unidad.
  @Test
  void anonymizePreviewExposesExactlyTheExpectedTopLevelKeys() {
    var service = mock(EligibleInteractionsService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new EligibleInteractionsController(service, auth, courses);
    when(auth.require()).thenReturn(actor);
    UUID interactionId = UUID.fromString("e1111111-1111-1111-1111-111111111111");

    UUID course = UUID.randomUUID();
    var raw = new ObjectMapper().createObjectNode();
    raw.put("id", interactionId.toString());
    raw.put("author", "Caso anonimizado");
    raw.putObject("challengeContext").put("statement", "Enunciado real");
    raw.putArray("transcript");
    raw.putObject("metadata");
    when(service.anonymizePreview(course, interactionId)).thenReturn(Optional.of(raw));
    var preview = controller.preview(course, interactionId).getBody();
    var keys = new ArrayList<String>();
    preview.fieldNames().forEachRemaining(keys::add);

    assertThat(keys)
        .containsExactlyInAnyOrder("id", "author", "challengeContext", "transcript", "metadata");
  }

  @Test
  void previewThrowsNotFoundWhenTheInteractionIsUnknown() {
    var service = mock(EligibleInteractionsService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller = new EligibleInteractionsController(service, auth, courses);
    UUID courseId = UUID.randomUUID();
    UUID interactionId = UUID.randomUUID();
    when(auth.require()).thenReturn(actor);
    when(service.anonymizePreview(courseId, interactionId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.preview(courseId, interactionId))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception).value()).isEqualTo(404);
              assertThat(exception.code()).isEqualTo("LLM_ELIGIBLE_INTERACTION_NOT_FOUND");
              assertThat(exception.params()).containsEntry("interactionId", interactionId.toString());
            });
  }
}

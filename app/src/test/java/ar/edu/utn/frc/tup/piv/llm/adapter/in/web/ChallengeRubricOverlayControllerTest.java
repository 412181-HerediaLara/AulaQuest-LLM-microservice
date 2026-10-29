package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.OverlayInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService.ChallengeOverlayVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class ChallengeRubricOverlayControllerTest {
  private final ChallengeRubricOverlayService overlay = mock(ChallengeRubricOverlayService.class);
  private final GoldenSetAuthorization identityAuthorization = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courseAuthorization = mock(CourseAuthorization.class);
  private final ChallengeRubricOverlayController controller =
      new ChallengeRubricOverlayController(overlay, identityAuthorization, courseAuthorization);

  private final CallerIdentity actor =
      new CallerIdentity("admin-service", UUID.randomUUID(), "request", null);

  @Test
  void listAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);
    when(overlay.listByChallenge(course, challenge)).thenReturn(List.of());

    var page = controller.list(course, challenge);

    assertThat(page.items()).isEmpty();
    verify(courseAuthorization).requireCourseTeacher(course, actor);
  }

  @Test
  void getAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);
    var ov =
        new ChallengeOverlayVersion(
            version,
            UUID.randomUUID(),
            1,
            "Overlay",
            "DRAFT",
            1,
            "MODULAR_CUSTOM",
            "Guía",
            List.of(),
            UUID.randomUUID());
    when(overlay.get(course, challenge, version)).thenReturn(ov);

    var result = controller.get(course, challenge, version);

    assertThat(result.id()).isEqualTo(version);
  }

  @Test
  void createAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), baseline = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);
    var created =
        new ChallengeOverlayVersion(
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            "Overlay",
            "DRAFT",
            1,
            "MODULAR_CUSTOM",
            "",
            List.of(),
            baseline);
    when(overlay.createDraft(any(ChallengeRubricOverlayService.CreateDraftRequest.class)))
        .thenReturn(created);

    var response =
        controller.create(
            course,
            challenge,
            new ChallengeRubricOverlayController.CreateOverlayRequest("Overlay", baseline));

    assertThat(response.getBody().name()).isEqualTo("Overlay");
    verify(courseAuthorization).requireCourseMutation(course, actor);
  }

  @Test
  void autosaveAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);
    var input = new OverlayInputRequest("Overlay", "Guía", List.of());
    var saved =
        new ChallengeOverlayVersion(
            version,
            UUID.randomUUID(),
            1,
            "Overlay",
            "DRAFT",
            2,
            "MODULAR_CUSTOM",
            "Guía",
            List.of(),
            UUID.randomUUID());
    when(overlay.autosave(any(ChallengeRubricOverlayService.AutosaveRequest.class)))
        .thenReturn(saved);

    var result = controller.autosave(course, challenge, version, 5, input);

    assertThat(result.revision()).isEqualTo(2);
  }

  @Test
  void publishAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);

    var response = controller.publish(course, challenge, version);

    assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
    verify(overlay).publish(course, challenge, version, actor);
  }

  @Test
  void createNextVersionAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);
    var next =
        new ChallengeOverlayVersion(
            UUID.randomUUID(),
            UUID.randomUUID(),
            2,
            "Overlay v2",
            "DRAFT",
            1,
            "MODULAR_CUSTOM",
            "",
            List.of(),
            UUID.randomUUID());
    when(overlay.createNextVersion(course, challenge, version, actor)).thenReturn(next);

    var response = controller.createNextVersion(course, challenge, version);

    assertThat(response.getBody().version()).isEqualTo(2);
  }

  @Test
  void effectiveAuthorizesAndDelegates() {
    UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), version = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    when(identityAuthorization.requirePermittedUser()).thenReturn(actor);
    var dim =
        new EffectiveDimension(
            "a", "A", "c", null, BigDecimal.valueOf(100), EffectiveDimension.Origin.OVERLAY);
    when(overlay.getEffectiveProfile(course, challenge, version)).thenReturn(List.of(dim));

    var profile = controller.effective(course, challenge, version);

    assertThat(profile.dimensions()).hasSize(1);
  }
}

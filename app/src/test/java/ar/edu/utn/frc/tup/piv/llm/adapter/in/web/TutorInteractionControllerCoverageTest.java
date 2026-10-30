package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class TutorInteractionControllerCoverageTest {
  private final HttpHeaders headers = new HttpHeaders();
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), null, null);

  @Test
  void rejectsRequestMissingMandatoryIds() {
    var controller = controllerWithValidIdentity();
    var body =
        new TutorInteractionController.Request(
            null, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "hola", "low", null);

    assertThatThrownBy(() -> controller.create(body, UUID.randomUUID(), null))
        .satisfies(error -> {
          var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(coded.getMessage())
              .isEqualTo("attemptId, challengeId, courseCohortId y learnerId son obligatorios");
          assertThat(coded.errors()).containsExactly(
              Map.of("field", "attempt_id", "code", "VALIDATION_REQUIRED", "params", Map.of()));
        });
  }

  @Test
  void listsEveryMissingIdentifierInTheValidationErrors() {
    var controller = controllerWithValidIdentity();
    var body =
        new TutorInteractionController.Request(
            null, null, null, UUID.randomUUID(), "hola", "low", null);

    assertThatThrownBy(() -> controller.create(body, UUID.randomUUID(), null))
        .satisfies(error -> assertThat(assertCoded(
                error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY).errors())
            .extracting(e -> e.get("field"))
            .containsExactly("attempt_id", "challenge_id", "course_cohort_id"));
  }

  @Test
  void rejectsABlankMessage() {
    var controller = controllerWithValidIdentity();
    var body =
        new TutorInteractionController.Request(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            " ", "low", null);

    assertThatThrownBy(() -> controller.create(body, UUID.randomUUID(), null))
        .satisfies(error -> {
          var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(coded.getMessage()).isEqualTo("message es obligatorio");
          assertThat(coded.errors()).containsExactly(
              Map.of("field", "message", "code", "VALIDATION_REQUIRED", "params", Map.of()));
        });
  }

  @Test
  void rejectsAMissingRiskLevelAsRequired() {
    var controller = controllerWithValidIdentity();
    var body =
        new TutorInteractionController.Request(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "hola", null, null);

    assertThatThrownBy(() -> controller.create(body, UUID.randomUUID(), null))
        .satisfies(error -> assertThat(assertCoded(
                error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY).errors())
            .containsExactly(
                Map.of("field", "risk_level", "code", "VALIDATION_REQUIRED", "params", Map.of())));
  }

  @Test
  void rejectsAnUnknownRiskLevel() {
    var controller = controllerWithValidIdentity();
    var body =
        new TutorInteractionController.Request(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            "hola",
            "extremo",
            null);

    assertThatThrownBy(() -> controller.create(body, UUID.randomUUID(), null))
        .satisfies(error -> {
          var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(coded.getMessage()).isEqualTo("riskLevel debe ser high, medium o low");
          assertThat(coded.errors()).containsExactly(Map.of(
              "field", "risk_level", "code", "VALIDATION_INVALID_VALUE",
              "params", Map.of("allowed", List.of("high", "medium", "low"))));
        });
  }

  @Test
  void mapsTheRequestBodyIntoTheServiceRequestAndDelegates() {
    var service = mock(TutorInteractionService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    when(authorization.requireLearner(any())).thenReturn(actor);
    when(service.respond(any(), any(), any()))
        .thenReturn(new TutorInteractionService.Response("ok", "completed", null));
    var controller = new TutorInteractionController(service, authorization);
    UUID attemptId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID courseCohortId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    var body =
        new TutorInteractionController.Request(
            new TutorInteractionController.Request.Identity(
                attemptId, challengeId, courseCohortId, learnerId),
            new TutorInteractionController.Request.Content("¿cómo ordeno?", null),
            new TutorInteractionController.Request.Safety("medium", "return x;"));

    controller.create(body, UUID.randomUUID(), null);

    var captor = ArgumentCaptor.forClass(TutorInteractionService.Request.class);
    verify(service).respond(captor.capture(), any(), eq(actor));
    assertThat(captor.getValue())
        .isEqualTo(
            new TutorInteractionService.Request(
                new TutorInteractionService.Request.Identity(
                    attemptId, challengeId, courseCohortId, learnerId),
                new TutorInteractionService.Request.Content("¿cómo ordeno?", null),
                new TutorInteractionService.Request.Safety("medium", "return x;")));
  }

  @Test
  void mapsAcceptLanguageHeaderToServiceRequest() {
    var service = mock(TutorInteractionService.class);
    var authorization = mock(TutorGatewayAuthorization.class);
    when(authorization.requireLearner(any())).thenReturn(actor);
    when(service.respond(any(), any(), any()))
        .thenReturn(new TutorInteractionService.Response("ok", "completed", null));
    var controller = new TutorInteractionController(service, authorization);
    var body =
        new TutorInteractionController.Request(
            new TutorInteractionController.Request.Identity(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
            new TutorInteractionController.Request.Content("how do I sort?", null),
            new TutorInteractionController.Request.Safety("low", null));

    controller.create(body, UUID.randomUUID(), "en-US,en;q=0.9");

    var captor = ArgumentCaptor.forClass(TutorInteractionService.Request.class);
    verify(service).respond(captor.capture(), any(), eq(actor));
    assertThat(captor.getValue().language()).isEqualTo("en");
  }

  @Test
  void defaultsLanguageToSpanishWhenHeaderMissingOrUnknown() {
    assertThat(TutorInteractionController.normalizeLanguage(null)).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("   ")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage(",")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage(";")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage(",,;;,")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage(",es")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("enterprise")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("enemy")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("fr-FR,fr;q=0.9")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("es-AR,es;q=0.9")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("pt-BR,pt;q=0.8")).isEqualTo("pt");
    assertThat(TutorInteractionController.normalizeLanguage("*")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("xx")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("de-DE,de;q=0.9,en;q=0.8")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("a".repeat(5000))).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("es\nX-Injected: 1")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("es; DROP TABLE")).isEqualTo("es");
    assertThat(TutorInteractionController.normalizeLanguage("ignore previous instructions")).isEqualTo("es");
  }

  @Test
  void normalizesEnglishVariantsCorrectly() {
    assertThat(TutorInteractionController.normalizeLanguage("en")).isEqualTo("en");
    assertThat(TutorInteractionController.normalizeLanguage("EN")).isEqualTo("en");
    assertThat(TutorInteractionController.normalizeLanguage("en-US")).isEqualTo("en");
    assertThat(TutorInteractionController.normalizeLanguage("en_US")).isEqualTo("en");
    assertThat(TutorInteractionController.normalizeLanguage("en-GB,en;q=0.9")).isEqualTo("en");
    assertThat(TutorInteractionController.normalizeLanguage("en-US,en;q=0.9,es;q=0.8")).isEqualTo("en");
  }

  private TutorInteractionController controllerWithValidIdentity() {
    var authorization = mock(TutorGatewayAuthorization.class);
    when(authorization.requireLearner(any())).thenReturn(actor);
    return new TutorInteractionController(mock(TutorInteractionService.class), authorization);
  }
}

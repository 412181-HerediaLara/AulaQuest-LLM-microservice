package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.List;
import org.junit.jupiter.api.Test;

class PersonalKeyControllerTest {
  @Test
  void everyUseOfTheRouteIsAccepted() {
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      assertThat(PersonalKeyController.use(use.wire())).isEqualTo(use);
    }
    assertThat(PersonalKeyController.use(" Agent ")).isEqualTo(PersonalKeyUse.AGENT);
  }

  @Test
  void anUnknownFunctionIsRejectedListingTheOnesThatAreAllowed() {
    for (String unknown : new String[] {"social_moderation", "", "../tutor"}) {
      assertThatThrownBy(() -> PersonalKeyController.use(unknown)).isInstanceOfSatisfying(CodedException.class, error -> {
        assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(error.errors()).singleElement().satisfies(fieldError -> {
          assertThat(fieldError).containsEntry("field", "function");
          assertThat(fieldError.get("params")).isEqualTo(java.util.Map.of("allowed", List.of("generator", "tutor", "code_agent", "moderator", "authoring",
            "practical_grader", "open_answer_grader", "agent", "evaluator", "embedding")));
        });
      }).hasMessageContaining("no se usa para esta función");
    }
  }

  @Test
  void onlyAnActiveGestorOfTheCourseCountsAsManager() {
    var membership = (java.util.function.BiFunction<String, String, Boolean>) (role, status) ->
        PersonalKeyController.isManager(new ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort
            .Membership(role, status, true, true));

    assertThat(membership.apply("GESTOR", "ACTIVE")).isTrue();
    assertThat(membership.apply("gestor", "ACTIVO")).isTrue();
    assertThat(membership.apply("PROFESSOR", "ACTIVE")).isFalse();
    assertThat(membership.apply("TEACHER", "ACTIVE")).isFalse();
    assertThat(membership.apply("GESTOR", "INACTIVE")).isFalse();
    assertThat(PersonalKeyController.isManager(null)).isFalse();
  }
}

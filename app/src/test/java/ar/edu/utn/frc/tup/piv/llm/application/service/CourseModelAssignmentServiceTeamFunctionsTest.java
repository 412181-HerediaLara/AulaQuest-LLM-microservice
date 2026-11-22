package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.junit.jupiter.api.Test;

class CourseModelAssignmentServiceTeamFunctionsTest {
  @Test
  void aCourseCanAssignItsOwnModelToEvaluatorBAndTheArbiter() {
    assertThat(CourseModelAssignmentService.COURSE_FUNCTIONS)
        .contains(ModelFunction.EVALUATOR_B, ModelFunction.EVALUATOR_ARBITER)
        .allMatch(ModelFunction::courseAssignable);
  }
}

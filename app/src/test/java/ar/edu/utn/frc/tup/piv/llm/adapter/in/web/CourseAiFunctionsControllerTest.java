package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiFunctionsService.Fallback;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiFunctionsService.FunctionState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class CourseAiFunctionsControllerTest {
  @Test
  void serializesTheCourseReasonAndOmitsItWhenAbsent() {
    var json = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    var blocked = new FunctionState(ModelFunction.TUTOR, "UNAVAILABLE", "COURSE_AI_DISABLED", "ORGANIZATION",
        null, new Fallback(false, null, null, null), null, null, null);
    var other = new FunctionState(ModelFunction.EMBEDDING, "AVAILABLE", null, "ORGANIZATION",
        null, new Fallback(false, null, null, null), null, null, null);

    Object blockedItem = ReflectionTestUtils.invokeMethod(CourseAiFunctionsController.class, "item", blocked);
    Object otherItem = ReflectionTestUtils.invokeMethod(CourseAiFunctionsController.class, "item", other);

    assertThat(json.valueToTree(blockedItem).get("unavailable_reason").asText()).isEqualTo("COURSE_AI_DISABLED");
    assertThat(json.valueToTree(otherItem).has("unavailable_reason")).isFalse();
  }
}

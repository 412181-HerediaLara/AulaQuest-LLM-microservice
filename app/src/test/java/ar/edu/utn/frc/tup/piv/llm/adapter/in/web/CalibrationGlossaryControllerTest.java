package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationGlossaryController.GlossaryResponse;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.TeacherGlossary;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El glosario por HTTP sin Spring: idioma por defecto, idiomas válidos y 400 para uno que no existe. */
class CalibrationGlossaryControllerTest {

  private static final UUID TEACHER = UUID.fromString("66666666-6666-4666-8666-666666666666");

  private final TeacherGlossary glossary = new TeacherGlossary(new ObjectMapper());
  private final CalibrationGlossaryController controller = new CalibrationGlossaryController(glossary);

  @BeforeEach
  void authenticate() {
    HumanPrincipalTestSupport.asHumanUser(TEACHER, "PROFESSOR");
  }

  @AfterEach
  void clear() {
    HumanPrincipalTestSupport.clear();
  }

  @Test
  void withoutLangTheGlossaryIsInSpanish() {
    GlossaryResponse response = controller.glossary(null, "req", null);

    assertThat(response.lang()).isEqualTo("es");
    assertThat(response.terms()).isNotEmpty();
    assertThat(response.terms()).allSatisfy(term -> assertThat(term.brief()).hasSizeLessThanOrEqualTo(110));
  }

  @Test
  void eachSupportedLanguageComesWithTheSameTerms() {
    int size = controller.glossary("es", "req", null).terms().size();

    assertThat(controller.glossary("en", "req", null).terms()).hasSize(size);
    assertThat(controller.glossary("pt", "req", null).terms()).hasSize(size);
    assertThat(controller.glossary("en", "req", null).terms().get(0).name()).isEqualTo("Calibration");
  }

  @Test
  void anUnknownLanguageIsAValidationProblem() {
    assertThatThrownBy(() -> controller.glossary("fr", "req", null))
        .isInstanceOf(CodedException.class)
        .hasMessageContaining("idioma");
  }
}

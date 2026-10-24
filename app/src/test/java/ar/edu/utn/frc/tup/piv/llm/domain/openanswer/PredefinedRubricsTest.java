package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Catálogo de rúbricas predefinidas del corrector (L4). */
class PredefinedRubricsTest {

  // El texto por defecto que usaba el juez antes del catálogo: moverlo al
  // catálogo no puede cambiar cómo se corrige.
  private static final String DEFAULT_TEXT_BEFORE_THE_CATALOG =
      "La respuesta es correcta si responde lo que pide el enunciado, sin errores conceptuales y de "
          + "acuerdo con el material de referencia. Puntaje 1 si es correcta y completa, entre 0 y 1 "
          + "si es parcialmente correcta, 0 si es incorrecta, ajena a la pregunta o vacía de contenido.";

  @Test
  void theCatalogListsTheSixRubricsInOrder() {
    assertThat(PredefinedRubrics.all())
        .extracting(PredefinedRubric::id)
        .containsExactly("general-criteria", "concept-explanation", "definition-elements",
            "comparison", "applied-example", "process-steps");
    assertThat(PredefinedRubrics.all()).allMatch(rubric -> rubric.version() == 1);
  }

  @Test
  void theDefaultRubricKeepsTheTextTheGraderUsedBefore() {
    PredefinedRubric fallback = PredefinedRubrics.defaultRubric();

    assertThat(fallback.id()).isEqualTo(PredefinedRubrics.DEFAULT_ID);
    assertThat(fallback.isDefault()).isTrue();
    assertThat(fallback.gradingInstructions()).isEqualTo(DEFAULT_TEXT_BEFORE_THE_CATALOG);
    assertThat(PredefinedRubrics.all()).filteredOn(PredefinedRubric::isDefault).hasSize(1);
  }

  @Test
  void theCatalogCannotBeChangedFromOutside() {
    assertThatThrownBy(() -> PredefinedRubrics.all().add(PredefinedRubrics.defaultRubric()))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void aRepeatedIdIsRejected() {
    var first = rubric("comparison", true);
    var repeated = rubric("comparison", false);

    assertThatThrownBy(() -> PredefinedRubrics.validated(List.of(first, repeated)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("comparison");
  }

  @Test
  void theCatalogNeedsExactlyOneDefault() {
    assertThatThrownBy(() -> PredefinedRubrics.validated(
            List.of(rubric("comparison", false), rubric("process-steps", false))))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> PredefinedRubrics.validated(
            List.of(rubric("comparison", true), rubric("process-steps", true))))
        .isInstanceOf(IllegalStateException.class);
    assertThat(PredefinedRubrics.validated(
            List.of(rubric("comparison", true), rubric("process-steps", false))))
        .hasSize(2);
  }

  private static PredefinedRubric rubric(String id, boolean isDefault) {
    return new PredefinedRubric(id, 1, "Título", "Cuándo usarla.", "Texto.", isDefault);
  }
}

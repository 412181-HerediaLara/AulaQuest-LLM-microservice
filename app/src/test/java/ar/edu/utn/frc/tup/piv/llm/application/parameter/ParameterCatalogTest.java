package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Label;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Limits;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Range;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Readiness;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Type;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.ValueType;
import java.util.List;
import org.junit.jupiter.api.Test;

class ParameterCatalogTest {

  private static final Label LABEL = new Label("Nombre", "Descripción");

  /** Si esta lista cambia, hay que subir {@link ParameterCatalog#CATALOG_VERSION} y actualizar ambos. */
  private static final int SNAPSHOT_VERSION = 3;
  private static final String SNAPSHOT = "["
      + "DeclaredParameter[key=t07.chat.max_messages_per_exercise, "
      + "label=Label[name=Máximo de mensajes por desafío, description=Mensajes que un alumno puede enviar al tutor "
      + "por desafío. 0 quita el tope. Subirlo aumenta el gasto de IA.], type=SYSTEM, valueType=INTEGER, "
      + "limits=Limits[defaultValue=15, range=Range[min=0, max=1000]], readiness=READY], "
      + "DeclaredParameter[key=t07.chat.daily_queries_per_student, "
      + "label=Label[name=Consultas diarias al tutor por alumno, description=Consultas por día (UTC) de cada alumno "
      + "al tutor. Al agotarlas recibe un 429. Subirlo aumenta el gasto de IA.], type=SYSTEM, valueType=INTEGER, "
      + "limits=Limits[defaultValue=60, range=Range[min=1, max=10000]], readiness=READY]]";

  @Test
  void changingTheDeclaredListRequiresBumpingTheCatalogVersion() {
    assertThat(ParameterCatalog.parameters().toString()).isEqualTo(SNAPSHOT);
    assertThat(ParameterCatalog.CATALOG_VERSION).isEqualTo(SNAPSHOT_VERSION);
  }

  @Test
  void everyKeyBelongsToTema07AndIsNeitherAParNorASysKey() {
    assertThat(ParameterCatalog.parameters()).allSatisfy(parameter ->
        assertThat(parameter.key()).startsWith("t07.").doesNotStartWith("PAR-").doesNotStartWith("SYS-"));
  }

  @Test
  void theDeclaredDefaultsAreTheOnesTheCodeUses() {
    assertThat(ParameterCatalog.find(ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE)).get()
        .extracting(DeclaredParameter::defaultValue).isEqualTo(15);
    assertThat(ParameterCatalog.find(ParameterCatalog.CHAT_DAILY_QUERIES_PER_STUDENT)).get()
        .extracting(DeclaredParameter::defaultValue).isEqualTo(60);
  }

  @Test
  void anUnknownKeyIsNotFound() {
    assertThat(ParameterCatalog.find("t07.nope")).isEmpty();
  }

  @Test
  void aForeignOrTooLongKeyIsRejected() {
    for (String key : List.of("PAR-02", "SYS-1", "other.key", "", "t07." + "x".repeat(47))) {
      assertThatThrownBy(() -> integer(key, 1, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> integer(null, 1, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    assertThat(integer("t07." + "x".repeat(46), 1, 0L, 10L).key()).hasSize(50);
  }

  @Test
  void aDefaultOutsideTheRangeOrNotNumericIsRejected() {
    assertThatThrownBy(() -> integer("t07.x", 11, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> integer("t07.x", -1, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeclaredParameter("t07.x", LABEL, Type.SYSTEM, ValueType.INTEGER,
        new Limits("ten", null), Readiness.READY)).isInstanceOf(IllegalArgumentException.class);
    assertThat(integer("t07.x", 10, 0L, 10L).defaultValue()).isEqualTo(10);
    assertThat(integer("t07.x", 5, null, null).defaultValue()).isEqualTo(5);
  }

  @Test
  void theLabelNeedsANameAndRespectsTheContractLengths() {
    assertThatThrownBy(() -> new Label(" ", "x")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Label(null, "x")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Label("n".repeat(101), "x")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Label("n", "d".repeat(501))).isInstanceOf(IllegalArgumentException.class);
    assertThat(new Label("n".repeat(100), null).name()).hasSize(100);
    assertThat(new Label("n", "d".repeat(500)).description()).hasSize(500);
  }

  @Test
  void everyDeclaredLabelFitsTheContract() {
    assertThat(ParameterCatalog.parameters()).allSatisfy(parameter -> {
      assertThat(parameter.label().name()).isNotBlank().hasSizeLessThanOrEqualTo(100);
      assertThat(parameter.label().description()).hasSizeLessThanOrEqualTo(500);
    });
  }

  private static DeclaredParameter integer(String key, int value, Long min, Long max) {
    return new DeclaredParameter(key, LABEL, Type.SYSTEM, ValueType.INTEGER,
        new Limits(value, new Range(min, max)), Readiness.READY);
  }
}

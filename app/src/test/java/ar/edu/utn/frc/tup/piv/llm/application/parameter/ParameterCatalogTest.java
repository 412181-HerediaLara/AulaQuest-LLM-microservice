package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Range;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Readiness;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.Type;
import ar.edu.utn.frc.tup.piv.llm.domain.parameter.DeclaredParameter.ValueType;
import java.util.List;
import org.junit.jupiter.api.Test;

class ParameterCatalogTest {

  /** Si esta lista cambia, hay que subir {@link ParameterCatalog#CATALOG_VERSION} y actualizar ambos. */
  private static final int SNAPSHOT_VERSION = 1;
  private static final String SNAPSHOT = "["
      + "DeclaredParameter[key=t07.chat.max_messages_per_exercise, type=SYSTEM, valueType=INTEGER, "
      + "defaultValue=15, range=Range[min=0, max=1000], readiness=PLANNED], "
      + "DeclaredParameter[key=t07.chat.daily_queries_per_student, type=SYSTEM, valueType=INTEGER, "
      + "defaultValue=60, range=Range[min=1, max=10000], readiness=PLANNED]]";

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
  void aForeignKeyIsRejected() {
    for (String key : List.of("PAR-02", "SYS-1", "other.key", "")) {
      assertThatThrownBy(() -> integer(key, 1, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> integer(null, 1, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aDefaultOutsideTheRangeOrNotNumericIsRejected() {
    assertThatThrownBy(() -> integer("t07.x", 11, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> integer("t07.x", -1, 0L, 10L)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeclaredParameter("t07.x", Type.SYSTEM, ValueType.INTEGER, "ten", null,
        Readiness.READY)).isInstanceOf(IllegalArgumentException.class);
    assertThat(integer("t07.x", 10, 0L, 10L).defaultValue()).isEqualTo(10);
    assertThat(integer("t07.x", 5, null, null).defaultValue()).isEqualTo(5);
  }

  private static DeclaredParameter integer(String key, int value, Long min, Long max) {
    return new DeclaredParameter(key, Type.SYSTEM, ValueType.INTEGER, value, new Range(min, max), Readiness.READY);
  }
}

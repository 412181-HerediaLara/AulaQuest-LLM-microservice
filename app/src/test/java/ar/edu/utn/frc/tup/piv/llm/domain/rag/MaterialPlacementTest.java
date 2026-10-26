package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MaterialPlacementTest {

  @Test
  void ofNullableConTodosNullDevuelveNull() {
    MaterialPlacement resultado = MaterialPlacement.ofNullable(null, null, null);
    assertThat(resultado).isNull();
  }

  @Test
  void ofNullableConAlgunValorDevuelveRecord() {
    UUID seccionId = UUID.randomUUID();
    MaterialPlacement resultado = MaterialPlacement.ofNullable(seccionId, null, null);
    assertThat(resultado).isNotNull();
    assertThat(resultado.courseSectionId()).isEqualTo(seccionId);
    assertThat(resultado.unitSectionId()).isNull();
    assertThat(resultado.unitOrder()).isNull();
  }

  @Test
  void ofNullableConTodosLosValoresDevuelveRecordCompleto() {
    UUID courseSectionId = UUID.randomUUID();
    UUID unitSectionId = UUID.randomUUID();
    Integer unitOrder = 3;
    MaterialPlacement resultado =
        MaterialPlacement.ofNullable(courseSectionId, unitSectionId, unitOrder);
    assertThat(resultado).isNotNull();
    assertThat(resultado.courseSectionId()).isEqualTo(courseSectionId);
    assertThat(resultado.unitSectionId()).isEqualTo(unitSectionId);
    assertThat(resultado.unitOrder()).isEqualTo(unitOrder);
  }

  @Test
  void ordenNegativoLanzaIllegalArgumentException() {
    UUID courseSectionId = UUID.randomUUID();
    assertThatThrownBy(() -> new MaterialPlacement(courseSectionId, null, -1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("-1");
  }

  @Test
  void ordenCeroEsValido() {
    UUID courseSectionId = UUID.randomUUID();
    MaterialPlacement placement = new MaterialPlacement(courseSectionId, null, 0);
    assertThat(placement.unitOrder()).isEqualTo(0);
  }
}

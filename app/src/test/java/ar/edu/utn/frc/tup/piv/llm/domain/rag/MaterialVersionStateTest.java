package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.ACTIVE;
import static ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.FAILED;
import static ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.QUEUED;
import static ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.READY;
import static ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.RETIRED;
import static ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState.RUNNING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** #3981 — máquina de estados de la versión de un material (LLM-EP09-H06). */
class MaterialVersionStateTest {

  /** Tabla esperada, escrita a mano para que un cambio en el enum no la arrastre. */
  private static final Set<List<MaterialVersionState>> VALID =
      Set.of(
          List.of(QUEUED, RUNNING),
          List.of(QUEUED, RETIRED),
          List.of(RUNNING, READY),
          List.of(RUNNING, FAILED),
          List.of(FAILED, QUEUED),
          List.of(FAILED, RETIRED),
          List.of(READY, ACTIVE),
          List.of(READY, RETIRED),
          List.of(ACTIVE, READY),
          List.of(ACTIVE, RETIRED));

  static Stream<Arguments> validTransitions() {
    return VALID.stream().map(t -> Arguments.of(t.get(0), t.get(1)));
  }

  static Stream<Arguments> invalidTransitions() {
    List<Arguments> invalid = new ArrayList<>();
    for (MaterialVersionState from : MaterialVersionState.values()) {
      for (MaterialVersionState to : MaterialVersionState.values()) {
        if (!VALID.contains(List.of(from, to))) {
          invalid.add(Arguments.of(from, to));
        }
      }
    }
    return invalid.stream();
  }

  @ParameterizedTest(name = "{0} -> {1} está permitida")
  @MethodSource("validTransitions")
  void validTransitionsReturnTheTarget(MaterialVersionState from, MaterialVersionState to) {
    assertThat(from.canTransitionTo(to)).isTrue();
    assertThat(from.transitionTo(to)).isEqualTo(to);
  }

  @ParameterizedTest(name = "{0} -> {1} se rechaza")
  @MethodSource("invalidTransitions")
  void invalidTransitionsThrowADomainException(MaterialVersionState from, MaterialVersionState to) {
    assertThat(from.canTransitionTo(to)).isFalse();
    assertThatThrownBy(() -> from.transitionTo(to))
        .isInstanceOf(InvalidMaterialVersionTransitionException.class)
        .hasMessageContaining(from + " -> " + to)
        .satisfies(
            e -> {
              var error = (InvalidMaterialVersionTransitionException) e;
              assertThat(error.from()).isEqualTo(from);
              assertThat(error.to()).isEqualTo(to);
            });
  }

  @Test
  @DisplayName("La matriz cubre las 36 combinaciones: 10 válidas y 26 inválidas")
  void theMatrixCoversEveryPair() {
    assertThat(validTransitions()).hasSize(10);
    assertThat(invalidTransitions()).hasSize(26);
  }

  @ParameterizedTest
  @EnumSource(MaterialVersionState.class)
  void aNullTargetIsRejected(MaterialVersionState from) {
    assertThat(from.canTransitionTo(null)).isFalse();
    assertThatThrownBy(() -> from.transitionTo(null))
        .isInstanceOf(InvalidMaterialVersionTransitionException.class);
  }

  @Test
  @DisplayName("#3986: una versión activa reemplazada vuelve a READY y puede reactivarse")
  void aReplacedActiveVersionGoesBackToReady() {
    assertThat(ACTIVE.transitionTo(READY).transitionTo(ACTIVE)).isEqualTo(ACTIVE);
  }

  @Test
  @DisplayName("Solo una versión READY puede activarse")
  void onlyReadyCanBeActivated() {
    assertThat(MaterialVersionState.values())
        .filteredOn(state -> state.canTransitionTo(ACTIVE))
        .containsExactly(READY);
  }

  @Test
  @DisplayName("RETIRED es el único estado final")
  void retiredIsTheOnlyTerminalState() {
    assertThat(MaterialVersionState.values())
        .filteredOn(MaterialVersionState::isTerminal)
        .containsExactly(RETIRED);
    assertThat(RETIRED.allowedTargets()).isEmpty();
  }

  @Test
  @DisplayName("Una versión FAILED se reintenta volviendo a QUEUED")
  void failedCanBeRetried() {
    assertThat(FAILED.transitionTo(QUEUED).transitionTo(RUNNING).transitionTo(READY))
        .isEqualTo(READY);
  }

  @Test
  @DisplayName("Solo la versión ACTIVE participa en búsquedas")
  void onlyActiveIsSearchable() {
    assertThat(MaterialVersionState.values())
        .filteredOn(MaterialVersionState::isSearchable)
        .containsExactly(ACTIVE);
  }

  @Test
  void allowedTargetsCannotBeModified() {
    assertThatThrownBy(() -> READY.allowedTargets().add(QUEUED))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  @DisplayName("#3980: una versión indexada es READY, ACTIVE o RETIRED según su fila")
  void indexedVersionsDeriveFromTheirDocumentRow() {
    assertThat(MaterialVersionState.ofIndexed(false, false)).isEqualTo(READY);
    assertThat(MaterialVersionState.ofIndexed(true, false)).isEqualTo(ACTIVE);
    assertThat(MaterialVersionState.ofIndexed(false, true)).isEqualTo(RETIRED);
    assertThat(MaterialVersionState.ofIndexed(true, true)).isEqualTo(RETIRED);
  }

  @Test
  @DisplayName("#3980: una versión sin documento toma el estado de su trabajo de ingesta")
  void pendingVersionsDeriveFromTheirJob() {
    assertThat(MaterialVersionState.ofPendingJob(RagJobState.QUEUED)).isEqualTo(QUEUED);
    assertThat(MaterialVersionState.ofPendingJob(RagJobState.RUNNING)).isEqualTo(RUNNING);
    assertThat(MaterialVersionState.ofPendingJob(RagJobState.FAILED)).isEqualTo(FAILED);
    assertThat(MaterialVersionState.ofPendingJob(RagJobState.DEAD_LETTER)).isEqualTo(FAILED);
  }

  @Test
  void aSucceededJobOrANullStateIsNotAPendingVersion() {
    assertThatThrownBy(() -> MaterialVersionState.ofPendingJob(RagJobState.SUCCEEDED))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MaterialVersionState.ofPendingJob(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anActiveVersionReportsItself() {
    var active = new MaterialVersion(java.util.UUID.randomUUID(), 2, ACTIVE, "abc", null, null);
    var ready = new MaterialVersion(java.util.UUID.randomUUID(), 3, READY, "def", null, null);

    assertThat(active.active()).isTrue();
    assertThat(ready.active()).isFalse();
  }
}

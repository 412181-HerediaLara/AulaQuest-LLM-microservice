package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class NameKeyTest {

  @Test
  void ignoresCaseAccentsAndRepeatedSpaces() {
    assertThat(NameKey.same("  Rúbrica   de  Programación ", "rubrica de programacion")).isTrue();
    assertThat(NameKey.same("RÚBRICA\u00A0Final", "rubrica final")).isTrue();
  }

  @Test
  void differentNamesStayDifferent() {
    assertThat(NameKey.same("Rúbrica A", "Rúbrica B")).isFalse();
  }

  @Test
  void nullBehavesAsEmpty() {
    assertThat(NameKey.of(null)).isEmpty();
    assertThat(NameKey.anyMatches(List.of("Uno", "DOS"), "dós")).isTrue();
    assertThat(NameKey.anyMatches(List.of("Uno"), "tres")).isFalse();
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HelpAudienceTitleTest {

  @ParameterizedTest
  @CsvSource({
      "MANUAL DE AYUDA PARA ESTUDIANTES,STUDENT",
      "Manual de ayuda para alumnos,STUDENT",
      "MANUAL DE AYUDA PARA DOCENTES,PROFESSOR",
      "MANUAL DE AYUDA PARA PROFESORES,PROFESSOR",
      "MANUAL DE AYUDA PARA GESTORES,GESTOR",
      "MANUAL  DE  AYUDA  PARA  ADMINISTRADORES,ADMIN",
      "Manual de ayuda para los gestores,GESTOR"})
  void readsTheAudienceFromTheCoverTitle(String text, HelpAudience expected) {
    assertThat(HelpAudienceTitle.declaredIn("Plataforma\n" + text + "\nVersión 2")).contains(expected);
  }

  @Test
  void withoutATitleThereIsNoDeclaredAudience() {
    assertThat(HelpAudienceTitle.declaredIn("Guía rápida de la plataforma")).isEqualTo(Optional.empty());
    assertThat(HelpAudienceTitle.declaredIn(null)).isEmpty();
    assertThat(HelpAudienceTitle.declaredIn("")).isEmpty();
  }
}

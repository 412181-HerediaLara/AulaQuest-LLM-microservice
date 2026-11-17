package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HelpAudienceTitleMarkdownTest {

  @Test
  void acceptsTheUsePhraseOfTheMarkdownCover() {
    assertThat(HelpAudienceTitle.declaredInCover("MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES"))
        .contains(HelpAudience.STUDENT);
    assertThat(HelpAudienceTitle.declaredInCover("Manual de uso de plataforma para los profesores"))
        .contains(HelpAudience.PROFESSOR);
  }

  @Test
  void stillAcceptsTheHelpPhrase() {
    assertThat(HelpAudienceTitle.declaredInCover("MANUAL DE AYUDA PARA GESTORES")).contains(HelpAudience.GESTOR);
    assertThat(HelpAudienceTitle.declaredInCover("manual de ayuda para las administradoras")).isEmpty();
    assertThat(HelpAudienceTitle.declaredInCover("Manual de ayuda para administradores")).contains(HelpAudience.ADMIN);
  }

  @Test
  void twoAudiencesOrNoneGiveEmpty() {
    assertThat(HelpAudienceTitle.declaredInCover(
        "MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES y MANUAL DE AYUDA PARA DOCENTES")).isEmpty();
    assertThat(HelpAudienceTitle.declaredInCover("MANUAL TEST ALUMNO")).isEmpty();
    assertThat(HelpAudienceTitle.declaredInCover(null)).isEmpty();
  }

  @Test
  void theSamePhraseTwiceIsOneAudience() {
    assertThat(HelpAudienceTitle.declaredInCover(
        "MANUAL DE USO DE PLATAFORMA PARA ALUMNOS / MANUAL DE AYUDA PARA ESTUDIANTES")).contains(HelpAudience.STUDENT);
  }

  @Test
  void thePdfRuleDoesNotChange() {
    assertThat(HelpAudienceTitle.declaredIn("MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES")).isEmpty();
    assertThat(HelpAudienceTitle.declaredIn("MANUAL DE AYUDA PARA ESTUDIANTES")).contains(HelpAudience.STUDENT);
  }
}

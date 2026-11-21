package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** La portada acepta las dos frases en PDF y en Markdown (SDD 20, R1). */
class HelpAudienceTitleMarkdownTest {

  @Test
  void acceptsTheUsePhraseInAnyFormat() {
    assertThat(HelpAudienceTitle.declaredIn("MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES"))
        .contains(HelpAudience.STUDENT);
    assertThat(HelpAudienceTitle.declaredIn("Manual de uso de plataforma para los profesores"))
        .contains(HelpAudience.PROFESSOR);
    assertThat(HelpAudienceTitle.declaredIn("MANUAL DE USO DE PLATAFORMA PARA DOCENTES"))
        .contains(HelpAudience.PROFESSOR);
  }

  @Test
  void toleratesAccentsCaseAndLineBreaks() {
    assertThat(HelpAudienceTitle.declaredIn("Manual de uso de\nplataforma para\nlos GESTORES"))
        .contains(HelpAudience.GESTOR);
    assertThat(HelpAudienceTitle.declaredIn("MANUAL DE USO DE PLATAFORMA PARA ADMINISTRADORES"))
        .contains(HelpAudience.ADMIN);
    assertThat(HelpAudienceTitle.declaredIn("manual de ayuda para las administradoras")).isEmpty();
  }

  @Test
  void twoAudiencesOrNoneGiveEmpty() {
    assertThat(HelpAudienceTitle.declaredIn(
        "MANUAL DE USO DE PLATAFORMA PARA ESTUDIANTES y MANUAL DE AYUDA PARA DOCENTES")).isEmpty();
    assertThat(HelpAudienceTitle.declaredIn("MANUAL TEST ALUMNO")).isEmpty();
    assertThat(HelpAudienceTitle.declaredIn(null)).isEmpty();
  }

  @Test
  void theSameAudienceWithBothPhrasesIsOneAudience() {
    assertThat(HelpAudienceTitle.declaredIn(
        "MANUAL DE USO DE PLATAFORMA PARA ALUMNOS / MANUAL DE AYUDA PARA ESTUDIANTES")).contains(HelpAudience.STUDENT);
  }
}

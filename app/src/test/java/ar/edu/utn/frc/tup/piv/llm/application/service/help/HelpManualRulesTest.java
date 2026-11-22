package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualRules.Occurrence;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpManualRules.Verdict;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Reglas comunes de PDF y Markdown (SDD 20, R1 a R5). */
class HelpManualRulesTest {

  // ---- R1: portada ----

  @Test
  void theCoverEndsAtTheFirstNumberedAreaOrFeature() {
    List<String> lines = List.of("logo", "MANUAL DE AYUDA PARA DOCENTES", "Índice", "4. Calificaciones ....... 3",
        "MANUAL DE AYUDA PARA ESTUDIANTES");

    assertThat(HelpManualRules.coverOf(lines)).contains("DOCENTES").doesNotContain("ESTUDIANTES", "Calificaciones");
    assertThat(HelpManualRules.coverOf(List.of("Portada", "4.2 Exportar notas", "texto"))).isEqualTo("Portada\n");
    assertThat(HelpManualRules.coverOf(List.of("# MANUAL DE USO DE PLATAFORMA PARA GESTORES", "## 1.1 Algo")))
        .contains("GESTORES");
    assertThat(HelpManualRules.coverOf(List.of("# 1. Área", "MANUAL DE AYUDA PARA GESTORES"))).isEmpty();
  }

  @Test
  void aCoverWithoutTitleOrWithTwoAudiencesIsRejectedWithTheCommonMessage() {
    assertThatThrownBy(() -> HelpManualRules.requireAudience("Guía rápida", HelpAudience.STUDENT))
        .isInstanceOf(HelpPdfValidationException.class).hasMessage(HelpManualRules.COVER_MESSAGE);
    assertThatThrownBy(() -> HelpManualRules.requireAudience(
        "MANUAL DE AYUDA PARA DOCENTES\nMANUAL DE USO DE PLATAFORMA PARA GESTORES", HelpAudience.PROFESSOR))
        .hasMessage(HelpManualRules.COVER_MESSAGE);
  }

  @Test
  void aNumberedLineBeforeTheTitleEndsTheCoverAndTheMessageSaysWhy() {
    String cover = HelpManualRules.coverOf(List.of("1.0 Borrador", "MANUAL DE AYUDA PARA DOCENTES", "4.2 Título"));

    assertThat(cover).isEmpty();
    assertThatThrownBy(() -> HelpManualRules.requireAudience(cover, HelpAudience.PROFESSOR))
        .hasMessage(HelpManualRules.COVER_MESSAGE);
    assertThat(HelpManualRules.COVER_MESSAGE).contains("antes de la primera línea numerada");
  }

  @Test
  void aCoverForAnotherAudienceNamesBoth() {
    assertThatThrownBy(() -> HelpManualRules.requireAudience("MANUAL DE USO DE PLATAFORMA PARA DOCENTES",
        HelpAudience.GESTOR))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessage("La portada declara la audiencia PROFESSOR y elegiste GESTOR");
  }

  @Test
  void bothCoverPhrasesAreAcceptedForTheChosenAudience() {
    HelpManualRules.requireAudience("MANUAL DE USO DE PLATAFORMA PARA DOCENTES", HelpAudience.PROFESSOR);
    HelpManualRules.requireAudience("MANUAL DE AYUDA PARA DOCENTES", HelpAudience.PROFESSOR);

    assertThat(HelpManualRules.COVER_MESSAGE).contains("MANUAL DE AYUDA PARA", "MANUAL DE USO DE PLATAFORMA PARA");
  }

  // ---- R4: ninguna funcionalidad publicable ----

  @Test
  void aManualWithoutPublishableFeaturesIsRejectedCountingTheSkippedOnes() {
    HelpPublishReport.Entry skipped = new HelpPublishReport.Entry("SKIPPED", "FEATURE_WITHOUT_BLOCKS", "1.1", "T",
        "m", null);
    HelpParsedManual empty = new HelpParsedManual(List.of(), List.of(),
        HelpManualRules.report(0, 0, List.of(skipped, skipped)));

    assertThatThrownBy(() -> HelpManualRules.requirePublishable(empty))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageStartingWith("El manual no tiene ninguna funcionalidad válida (2 omitidas)")
        .hasMessageContaining("4.2 Título");
  }

  // ---- R5: reporte ----

  @Test
  void theReportCountsEverythingButKeepsAtMost300Entries() {
    List<HelpPublishReport.Entry> entries = IntStream.range(0, 302)
        .mapToObj(i -> new HelpPublishReport.Entry(i % 2 == 0 ? "SKIPPED" : "WARNING", "X", null, null, "m", null))
        .toList();

    HelpPublishReport report = HelpManualRules.report(5, 2, entries);

    assertThat(report.publishedFeatures()).isEqualTo(5);
    assertThat(report.imageCount()).isEqualTo(2);
    assertThat(report.skippedFeatures()).isEqualTo(151);
    assertThat(report.warningCount()).isEqualTo(151);
    assertThat(report.entries()).hasSize(HelpManualRules.MAX_REPORT_ENTRIES);
  }

  // ---- R3: selección ----

  @Test
  void distinctFeaturesWithContentAreAllPublished() {
    List<Verdict<String>> verdicts = HelpManualRules.select(List.of(md("1.1", "Uno", 2, 3), md("1.2", "Dos", 1, 9)));

    assertThat(verdicts).allMatch(Verdict::published);
    assertThat(verdicts).extracting(Verdict::index).containsExactly(0, 1);
  }

  @Test
  void anEmptyOccurrenceOfAPublishedNumberIsIgnoredAndAnUnpublishedOneIsSkipped() {
    List<Verdict<String>> verdicts = HelpManualRules.select(List.of(
        pdf("4.4", "Exportar", 0, 2), pdf("4.5", "Solo título", 0, 2), pdf("4.4", "Exportar", 5, 9)));

    assertThat(verdicts.get(0).published()).isFalse();
    assertThat(verdicts.get(0).skipped()).isNull();
    assertThat(verdicts.get(1).skipped().code()).isEqualTo(HelpManualRules.FEATURE_WITHOUT_BLOCKS);
    assertThat(verdicts.get(1).skipped().message()).contains("(página 2)");
    assertThat(verdicts.get(2).published()).isTrue();
  }

  @Test
  void aRepeatedNumberKeepsTheOccurrenceWithMoreSections() {
    List<Verdict<String>> verdicts = HelpManualRules.select(List.of(pdf("4.4", "Índice", 1, 2),
        pdf("4.4", "Real", 5, 9)));

    assertThat(verdicts.get(1).published()).isTrue();
    HelpPublishReport.Entry entry = verdicts.get(0).skipped();
    assertThat(entry.severity()).isEqualTo(HelpManualRules.SKIPPED);
    assertThat(entry.code()).isEqualTo(HelpManualRules.FEATURE_NUMBER_DUPLICATED);
    assertThat(entry.featureNumber()).isEqualTo("4.4");
    assertThat(entry.featureTitle()).isEqualTo("Índice");
    assertThat(entry.line()).isNull();
    assertThat(entry.message()).isEqualTo("El número 4.4 está repetido (página 2): se publica la aparición de la"
        + " página 9, que tiene más apartados. Si es una entrada del índice, revisá que su título no quede cortado"
        + " en dos líneas");
  }

  @Test
  void onATieTheFirstOccurrenceWins() {
    List<Verdict<String>> verdicts = HelpManualRules.select(List.of(md("1.1", "Primera", 2, 3),
        md("1.1", "Segunda", 2, 10)));

    assertThat(verdicts.get(0).published()).isTrue();
    assertThat(verdicts.get(1).skipped().line()).isEqualTo(10);
    assertThat(verdicts.get(1).skipped().message())
        .isEqualTo("El número 1.1 está repetido: se publica la aparición de la línea 3, que aparece primero");
  }

  @Test
  void aRepeatedTitleAmongWinnersKeepsTheOccurrenceWithMoreSections() {
    List<Verdict<String>> verdicts = HelpManualRules.select(List.of(md("1.1", "Configuración", 1, 3),
        md("1.2", "Configuracion", 3, null)));

    assertThat(verdicts.get(1).published()).isTrue();
    assertThat(verdicts.get(0).skipped().code()).isEqualTo(HelpManualRules.FEATURE_TITLE_DUPLICATED);
    assertThat(verdicts.get(0).skipped().message())
        .isEqualTo("El título «Configuración» está repetido: se publica la aparición de otra parte del"
            + " manual, que tiene más apartados");
  }

  @Test
  void aNumberThatLosesByTitleIsNotPublishedSoItsEmptyMentionIsReported() {
    List<Verdict<String>> verdicts = HelpManualRules.select(List.of(md("1.1", "Mismo", 2, 1),
        md("1.2", "Mismo", 1, 5), md("1.2", "Vacía", 0, 9)));

    assertThat(verdicts.get(1).skipped().code()).isEqualTo(HelpManualRules.FEATURE_TITLE_DUPLICATED);
    assertThat(verdicts.get(2).skipped().code()).isEqualTo(HelpManualRules.FEATURE_WITHOUT_BLOCKS);
  }

  @Test
  void longTitlesAreShortenedInTheMessage() {
    String title = "T".repeat(200);

    String message = HelpManualRules.select(List.of(pdf("1.1", title, 1, 1), pdf("1.2", title, 1, 2)))
        .get(1).skipped().message();

    assertThat(message).contains("T".repeat(80) + "…").doesNotContain("T".repeat(81));
  }

  private static Occurrence<String> md(String number, String title, int blocks, Integer line) {
    return new Occurrence<>(number, title, blocks, line, null, title);
  }

  private static Occurrence<String> pdf(String number, String title, int blocks, int page) {
    return new Occurrence<>(number, title, blocks, null, page, title);
  }
}

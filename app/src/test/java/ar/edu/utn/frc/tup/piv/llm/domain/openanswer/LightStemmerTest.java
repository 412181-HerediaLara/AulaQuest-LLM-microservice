package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class LightStemmerTest {

  private static final LightStemmer STEMMER = LightStemmer.INSTANCE;

  private static List<String> stems(TermLanguage language, String... words) {
    return List.of(words).stream().map(word -> STEMMER.stem(word, language)).distinct().toList();
  }

  // El motivo del paso 3: el verbo, el sustantivo y el participio cuentan como un término.
  @Test
  void spanishJoinsTheFormsOfAWord() {
    assertThat(stems(TermLanguage.ES, "monitorear", "monitoreo", "monitoreado")).containsExactly("monitor");
    assertThat(stems(TermLanguage.ES, "normalizar", "normalizacion", "normalizando")).containsExactly("normaliz");
    assertThat(stems(TermLanguage.ES, "metrica", "metricas")).containsExactly("metric");
    assertThat(stems(TermLanguage.ES, "registran", "registrados", "registro")).containsExactly("registr");
  }

  @Test
  void portugueseJoinsTheFormsOfAWord() {
    assertThat(stems(TermLanguage.PT, "informacao", "informacoes", "informar")).containsExactly("inform");
    assertThat(stems(TermLanguage.PT, "padrao", "padroes")).containsExactly("padr");
    assertThat(stems(TermLanguage.PT, "escalavel", "escalar", "escala")).containsExactly("escal");
  }

  @Test
  void englishJoinsTheFormsOfAWord() {
    assertThat(stems(TermLanguage.EN, "monitor", "monitoring", "monitored", "monitors")).containsExactly("monitor");
    assertThat(stems(TermLanguage.EN, "measure", "measured", "measures", "measurement")).containsExactly("measur");
    assertThat(stems(TermLanguage.EN, "dependency", "dependencies")).containsExactly("dependenci");
    assertThat(stems(TermLanguage.EN, "validate", "validated", "validating", "validation"))
        .containsExactly("valid");
  }

  // Consonante doble tras "-ed"/"-ing", "-ion" tras t o s, y "-ate" solo si deja una raíz de 4 letras.
  @Test
  void englishUndoublesConsonantsAndJoinsNounsInIon() {
    assertThat(stems(TermLanguage.EN, "log", "logs", "logged")).containsExactly("log");
    assertThat(stems(TermLanguage.EN, "split", "splits", "splitting")).containsExactly("split");
    assertThat(stems(TermLanguage.EN, "insertion", "inserting", "inserts")).containsExactly("insert");
    assertThat(stems(TermLanguage.EN, "session", "sessions")).containsExactly("sess");
    assertThat(stems(TermLanguage.EN, "update", "updated", "updating", "updates")).containsExactly("updat");
    assertThat(STEMMER.stem("installed", TermLanguage.EN)).isEqualTo("install");
  }

  // La "s" final de "class", "status" o "analysis" no es un plural.
  @Test
  void englishKeepsTheSThatIsNotAPlural() {
    assertThat(STEMMER.stem("class", TermLanguage.EN)).isEqualTo("class");
    assertThat(STEMMER.stem("status", TermLanguage.EN)).isEqualTo("status");
    assertThat(STEMMER.stem("analysis", TermLanguage.EN)).isEqualTo("analysis");
  }

  // Una raíz conserva un largo mínimo y al menos una vocal.
  @Test
  void shortWordsAndStemsWithoutVowelsAreKept() {
    assertThat(STEMMER.stem("caso", TermLanguage.ES)).isEqualTo("caso");
    assertThat(STEMMER.stem("estado", TermLanguage.ES)).isEqualTo("estad");
    assertThat(STEMMER.stem("log", TermLanguage.EN)).isEqualTo("log");
    assertThat(STEMMER.stem("string", TermLanguage.EN)).isEqualTo("string");
    assertThat(STEMMER.stem("strings", TermLanguage.EN)).isEqualTo("string");
  }

  // Con el stemmer, "monitorear" en la respuesta cubre "monitoreo" del material.
  @Test
  void theAnalyzerWithTheStemmerMatchesAnotherFormOfTheTerm() {
    TermAnalyzer analyzer = new TermAnalyzer(TermLanguage.ES, STEMMER);

    assertThat(analyzer.contentWords("El monitoreo de las métricas"))
        .isEqualTo(analyzer.contentWords("monitorear la métrica"));
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class LightStemmerTest {

  private static final LightStemmer STEMMER = LightStemmer.INSTANCE;

  private static List<String> stems(TermLanguage language, String... words) {
    return List.of(words).stream().map(word -> STEMMER.stem(word, language)).distinct().toList();
  }

  // El motivo del paso 3: el verbo, el sustantivo y el participio cuentan como un término.
  @Test
  void spanishJoinsTheFormsOfAWord() {
    assertThat(stems(TermLanguage.ES, "monitorear", "monitoreo", "monitoreado")).containsExactly("monitor");
    assertThat(stems(TermLanguage.ES, "normalizar", "normalizacion", "normalizando")).containsExactly("normalic");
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
    assertThat(stems(TermLanguage.EN, "dependency", "dependencies", "dependent")).containsExactly("depend");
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

  // La "s" final de "class" o "status" no es un plural. Registro 2026-11-16:
  // "analysis" ya no queda entera, se junta con "analyze".
  @Test
  void englishKeepsTheSThatIsNotAPlural() {
    assertThat(STEMMER.stem("class", TermLanguage.EN)).isEqualTo("class");
    assertThat(STEMMER.stem("status", TermLanguage.EN)).isEqualTo("status");
    assertThat(STEMMER.stem("analysis", TermLanguage.EN)).isEqualTo(STEMMER.stem("analyze", TermLanguage.EN));
  }

  // Pares que tienen que juntarse: plurales de palabras cortas (revisión del PR #443) y la "y"
  // tras una vocal en inglés.
  @ParameterizedTest
  @CsvSource({
      "ES, dato, datos", "ES, base, bases", "ES, tipo, tipos", "ES, nodo, nodos", "ES, hilo, hilos",
      "ES, capa, capas", "ES, pila, pilas", "ES, red, redes", "ES, clase, clases",
      "ES, servicio, servicios", "PT, dado, dados", "PT, padrao, padroes", "EN, array, arrays",
      "EN, delay, delays", "EN, key, keys", "EN, query, queries", "EN, policy, policies",
      "EN, index, indexes", "EN, play, played"})
  void theseFormsAreTheSameTerm(TermLanguage language, String one, String other) {
    assertThat(STEMMER.stem(one, language)).isEqualTo(STEMMER.stem(other, language));
  }

  // Pares que no tienen que juntarse, y palabras cuya "s" final no es un plural.
  @ParameterizedTest
  @CsvSource({
      "ES, dato, dado", "ES, pila, pilar", "ES, red, rede", "ES, base, bas", "ES, nodo, nada",
      "EN, array, arrai", "EN, log, logic", "EN, table, tablet", "EN, class, clas"})
  void theseWordsAreDifferentTerms(TermLanguage language, String one, String other) {
    assertThat(STEMMER.stem(one, language)).isNotEqualTo(STEMMER.stem(other, language));
  }

  // Registro 2026-11-16: "analisis" ya no queda entera, se junta con "analizar".
  @Test
  void anSThatIsNotAPluralIsKept() {
    assertThat(STEMMER.stem("virus", TermLanguage.ES)).isEqualTo("virus");
    assertThat(STEMMER.stem("crisis", TermLanguage.ES)).isEqualTo("crisis");
    assertThat(STEMMER.stem("tesis", TermLanguage.ES)).isEqualTo("tesis");
    assertThat(STEMMER.stem("analisis", TermLanguage.ES)).isEqualTo(STEMMER.stem("analizar", TermLanguage.ES));
  }

  // Registro 2026-11-16: cada línea es una familia que tiene que quedar en una sola raíz.
  @ParameterizedTest(name = "{0}: {1}")
  @MethodSource("families")
  void familyIsOneTerm(TermLanguage language, String family) {
    assertThat(stems(language, normalized(family))).hasSize(1);
  }

  // Y estos pares, aunque se parezcan, son términos distintos.
  @ParameterizedTest(name = "{0}: {1}")
  @MethodSource("differentPairs")
  void pairIsTwoTerms(TermLanguage language, String pair) {
    assertThat(stems(language, normalized(pair))).hasSize(2);
  }

  // El pronombre pegado se quita solo de un verbo: "perla" y "charla" quedan.
  @Test
  void spanishDropsAPronounOnlyFromAVerb() {
    assertThat(STEMMER.stem("validarlo", TermLanguage.ES)).isEqualTo(STEMMER.stem("validar", TermLanguage.ES));
    assertThat(STEMMER.stem("validandolos", TermLanguage.ES)).isEqualTo(STEMMER.stem("validar", TermLanguage.ES));
    assertThat(STEMMER.stem("perla", TermLanguage.ES)).isEqualTo("perl");
    assertThat(STEMMER.stem("charla", TermLanguage.ES)).isEqualTo("charl");
  }

  // La "z" final de la raíz pasa a "c", también en palabras cortas; no en "z" sola ni en "zz".
  @Test
  void spanishTurnsAFinalZIntoC() {
    assertThat(STEMMER.stem("luz", TermLanguage.ES)).isEqualTo("luc");
    assertThat(STEMMER.stem("luces", TermLanguage.ES)).isEqualTo("luc");
    assertThat(STEMMER.stem("analice", TermLanguage.ES)).isEqualTo("analic");
    assertThat(STEMMER.stem("z", TermLanguage.ES)).isEqualTo("z");
    assertThat(STEMMER.stem("jazz", TermLanguage.ES)).isEqualTo("jazz");
  }

  // Una palabra vacía vuelve vacía, como antes de las reglas del español.
  @Test
  void anEmptyWordStaysEmpty() {
    assertThat(STEMMER.stem("", TermLanguage.ES)).isEmpty();
  }

  // Un verbo en "-cionar" queda como su sustantivo, y una excepción gana a los sufijos.
  @Test
  void spanishVerbsInCionarJoinTheirNoun() {
    assertThat(STEMMER.stem("condicionar", TermLanguage.ES)).isEqualTo(STEMMER.stem("condicion", TermLanguage.ES));
    assertThat(STEMMER.stem("direccionar", TermLanguage.ES)).isEqualTo("direccion");
    assertThat(STEMMER.stem("gestionar", TermLanguage.ES)).isEqualTo("gestion");
  }

  // Cada idioma usa sus reglas: el pronombre pegado y la "z" son del español.
  @Test
  void eachLanguageKeepsItsRules() {
    assertThat(STEMMER.stem("validarlo", TermLanguage.PT)).isEqualTo("validarl");
    assertThat(STEMMER.stem("luz", TermLanguage.PT)).isEqualTo("luz");
    assertThat(STEMMER.stem("jazz", TermLanguage.EN)).isEqualTo("jazz");
  }

  // Inglés: verbos irregulares, "-ly" que no corta "apply" y la "l" doble.
  @Test
  void englishJoinsIrregularFormsAndKeepsApply() {
    assertThat(stems(TermLanguage.EN, "write", "wrote", "written", "writer")).hasSize(1);
    assertThat(stems(TermLanguage.EN, "apply", "applies", "application")).hasSize(1);
    assertThat(stems(TermLanguage.EN, "control", "controlled", "controller")).hasSize(1);
    assertThat(STEMMER.stem("installed", TermLanguage.EN)).isEqualTo("install");
  }

  // Portugués: un verbo en "-cionar" queda como su sustantivo en "-ção".
  @Test
  void portugueseVerbsInCionarJoinTheirNoun() {
    assertThat(stems(TermLanguage.PT, normalized("funcionar, função, funcional"))).hasSize(1);
    assertThat(stems(TermLanguage.PT, normalized("selecionar, seleção"))).hasSize(1);
  }

  static Stream<Arguments> families() throws IOException {
    return byLanguage("same-term");
  }

  static Stream<Arguments> differentPairs() throws IOException {
    return byLanguage("different-terms");
  }

  private static Stream<Arguments> byLanguage(String kind) throws IOException {
    Stream<Arguments> all = Stream.empty();
    for (TermLanguage language : TermLanguage.values()) {
      String resource = "/open-answer/stemmer/" + language.name().toLowerCase(Locale.ROOT) + "-" + kind + ".txt";
      all = Stream.concat(all, lines(resource).map(line -> Arguments.of(language, line)));
    }
    return all;
  }

  private static Stream<String> lines(String resource) throws IOException {
    try (InputStream in = LightStemmerTest.class.getResourceAsStream(resource)) {
      String text = new String(Objects.requireNonNull(in, resource).readAllBytes(), StandardCharsets.UTF_8);
      return text.lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList().stream();
    }
  }

  // Las palabras llegan al stemmer como en una respuesta: minúsculas y sin tildes.
  private static String[] normalized(String line) {
    return AnswerTerms.words(line).toArray(String[]::new);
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

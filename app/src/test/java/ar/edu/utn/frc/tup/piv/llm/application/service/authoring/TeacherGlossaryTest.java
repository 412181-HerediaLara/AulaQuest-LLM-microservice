package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.TeacherGlossary.Term;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** El recurso único del glosario: ids únicos, los tres idiomas completos, breves de un renglón y ampliadas con
 * contenido. Si el docente suma términos al JSON, este test los exige completos. */
class TeacherGlossaryTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final int MAX_BRIEF = 110;
  private static final List<String> REQUIRED_IDS = List.of("calibracion", "criterio", "peso", "niveles", "conducta",
      "ejemplo_de_nivel", "caso_de_referencia", "nota_de_referencia", "nota_propuesta_y_del_docente", "caso_mixto",
      "grilla_de_casos", "pauta", "guia_base", "tres_evaluadores", "en_revision", "borrador", "validar", "cargar",
      "calibrar");

  private final TeacherGlossary glossary = new TeacherGlossary(MAPPER);

  private static JsonNode raw() {
    try (InputStream in = TeacherGlossaryTest.class.getResourceAsStream(TeacherGlossary.RESOURCE)) {
      return MAPPER.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  void idsAreUniqueAndIncludeEveryRequiredConcept() {
    Set<String> ids = new HashSet<>();
    for (JsonNode term : raw().get("terms")) {
      assertThat(ids.add(term.get("id").asText())).as("id repetido " + term.get("id")).isTrue();
    }

    assertThat(ids).containsAll(REQUIRED_IDS);
  }

  @Test
  void theReferenceGradeIsTheTypicalCenterOfTheLevelAndNotTheOnlyPossibleGradeInEveryLanguage() {
    for (JsonNode term : raw().get("terms")) {
      if ("nota_de_referencia".equals(term.get("id").asText())) {
        assertThat(term.at("/es/extended").asText()).contains("centro típico", "no la única nota posible");
        assertThat(term.at("/en/extended").asText()).contains("typical center", "not the only possible grade");
        assertThat(term.at("/pt/extended").asText()).contains("centro típico", "não a única nota possível");
      }
      if ("grilla_de_casos".equals(term.get("id").asText())) {
        assertThat(term.at("/es/extended").asText()).contains("uno más justo y otro más sólido");
        assertThat(term.at("/en/extended").asText()).contains("one more borderline and one more solid");
        assertThat(term.at("/pt/extended").asText()).contains("um mais justo e outro mais sólido");
      }
    }
  }

  @Test
  void everyTermIsCompleteInTheThreeLanguages() {
    for (JsonNode term : raw().get("terms")) {
      for (String lang : TeacherGlossary.LANGUAGES) {
        JsonNode node = term.get(lang);
        String where = term.get("id").asText() + "/" + lang;
        assertThat(node).as(where).isNotNull();
        assertThat(node.path("name").asText()).as(where + " name").isNotBlank();
        assertThat(node.path("brief").asText()).as(where + " brief").isNotBlank().hasSizeLessThanOrEqualTo(MAX_BRIEF)
            .doesNotContain("\n");
        assertThat(node.path("extended").asText()).as(where + " extended").isNotBlank();
      }
    }
  }

  @Test
  void theThreeLanguagesHaveTheSameTermsInTheSameOrder() {
    List<String> es = glossary.entries("es").orElseThrow().terms().stream().map(Term::id).toList();

    assertThat(glossary.entries("en").orElseThrow().terms()).extracting(Term::id).containsExactlyElementsOf(es);
    assertThat(glossary.entries("pt").orElseThrow().terms()).extracting(Term::id).containsExactlyElementsOf(es);
  }

  @Test
  void aMissingOrBlankLanguageIsSpanishAndAnUnknownOneIsEmpty() {
    assertThat(glossary.entries(null).orElseThrow().lang()).isEqualTo("es");
    assertThat(glossary.entries(" ").orElseThrow().lang()).isEqualTo("es");
    assertThat(glossary.entries(" PT ").orElseThrow().lang()).isEqualTo("pt");
    assertThat(glossary.entries("fr")).isEmpty();
  }

  @Test
  void theMarkdownIsBuiltFromTheSpanishTerms() {
    String markdown = glossary.markdown();

    assertThat(markdown).startsWith("# Glosario del docente");
    for (Term term : glossary.entries("es").orElseThrow().terms()) {
      assertThat(markdown).contains("## " + term.name(), "**Breve:** " + term.brief());
    }
  }

  @Test
  void theReferenceGradeTermDoesNotGiveFixedRangesInAnyLanguage() {
    for (String lang : List.of("es", "en", "pt")) {
      String all = glossary.entries(lang).orElseThrow().terms().stream().map(Term::extended)
          .collect(java.util.stream.Collectors.joining("\n"));

      String to = "en".equals(lang) ? " to " : " a ";
      assertThat(all).as(lang).doesNotContain("15 a 35", "15 to 35", "45 a 65", "45 to 65", "75 a 95", "75 to 95")
          .contains("0" + to + "42", "43" + to + "75", "76" + to + "100");
    }
  }
}

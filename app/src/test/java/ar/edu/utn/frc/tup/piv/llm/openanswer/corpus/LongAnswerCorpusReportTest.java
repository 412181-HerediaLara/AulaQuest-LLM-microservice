package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTermsRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.LanguageDetector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermAnalyzer;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Level;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Baseline;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.BaselineEntry;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Scenario;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpusReport.Suggested;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LongAnswerCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LongAnswerCorpus.Kind;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LongAnswerCorpus.Question;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Mide el acervo de respuestas modelo largas (registro 2026-11-19) en cuatro variantes del camino sin IA: el tope de
 * 15 términos de antes, sin tope, sin tope con los umbrales según el largo (producción) y con los términos del
 * docente. Escribe {@code target/open-answer-long-report.md} y frena si una variante nueva empeora.
 */
class LongAnswerCorpusReportTest {

  private static final Map<String, Question> QUESTIONS = LongAnswerCorpus.questions();

  private static final List<Case> CASES = LongAnswerCorpus.cases();

  /** Las variantes que se comparan, en el orden del informe. */
  enum Variant {
    /** Antes del 2026-11-19: tope de 15 términos y umbrales fijos (v6). */
    BEFORE("before", "Antes: tope de 15, umbral fijo", LexicalCorpusReport.CAPPED_RULES, false),
    /** Solo sin tope, con los umbrales fijos. */
    UNLIMITED("unlimited", "Sin tope, umbral fijo", LexicalCorpusReport.RULES, false),
    /** Producción: sin tope y con los umbrales según el largo (v7). */
    NOW("now", "Sin tope, umbral según el largo (v7)", LexicalCorpusReport.RULES, true),
    /** Con los términos y sinónimos que dejó el docente al corregir. */
    TEACHER("teacher", "Términos del docente", null, false);

    private final String key;
    private final String label;
    private final KeyTermsRules rules;
    private final boolean lengthAdjusted;

    Variant(String keyParam, String labelParam, KeyTermsRules rulesParam, boolean lengthParam) {
      this.key = keyParam;
      this.label = labelParam;
      this.rules = rulesParam;
      this.lengthAdjusted = lengthParam;
    }

    Suggested suggest(Question question, String answer) {
      if (this == TEACHER) {
        return LexicalCorpusReport.suggestWithTeacherTerms(question.asLexical(), answer, question.teacherTerms());
      }
      return LexicalCorpusReport.suggest(question.asLexical(), answer, Scenario.WITH_REFERENCE, rules,
          LexicalCorpusReport.DETECT_LANGUAGE, LexicalCorpusReport.STEMMER, LexicalCorpusReport.NEGATION,
          LexicalCorpusReport.TERM_WEIGHTS, lengthAdjusted);
    }
  }

  /** Cuentas de una variante. */
  record Tally(int total, int agreed, List<String> falseCorrect, List<String> falseIncorrect,
      Map<Kind, Integer> agreedByKind) {

    BaselineEntry entry(Variant variant) {
      return new BaselineEntry("long", variant.key, total, agreed, falseCorrect.size(), falseIncorrect.size(), 0);
    }
  }

  private static Tally measure(Variant variant) {
    int agreed = 0;
    List<String> falseCorrect = new ArrayList<>();
    List<String> falseIncorrect = new ArrayList<>();
    Map<Kind, Integer> byKind = new EnumMap<>(Kind.class);
    for (Case c : CASES) {
      Suggested suggested = variant.suggest(QUESTIONS.get(c.question()), c.answer());
      if (suggested.name().equals(c.expectedLevel().name())) {
        agreed++;
        byKind.merge(c.kind(), 1, Integer::sum);
      }
      if (c.expectedLevel() == Level.INCORRECT && suggested == Suggested.CORRECT) {
        falseCorrect.add(c.id());
      }
      if (c.expectedLevel() == Level.CORRECT && suggested == Suggested.INCORRECT) {
        falseIncorrect.add(c.id());
      }
    }
    return new Tally(CASES.size(), agreed, falseCorrect, falseIncorrect, byKind);
  }

  private static Map<Variant, Tally> all() {
    Map<Variant, Tally> tallies = new EnumMap<>(Variant.class);
    for (Variant variant : Variant.values()) {
      tallies.put(variant, measure(variant));
    }
    return tallies;
  }

  private static Baseline saved() throws Exception {
    return OpenAnswerCorpus.JSON.readValue(LongAnswerCorpus.DIR.resolve(LongAnswerCorpus.BASELINE).toFile(),
        Baseline.class);
  }

  @Test
  void writesTheReportAndTheBaselineOfToday() throws Exception {
    Map<Variant, Tally> tallies = all();
    String md = markdown(tallies);
    Path target = OpenAnswerCorpus.DIR.toAbsolutePath().getParent().getParent().getParent().getParent()
        .resolve("target");
    Files.createDirectories(target);
    Files.writeString(target.resolve("open-answer-long-report.md"), md, StandardCharsets.UTF_8);
    Baseline today = new Baseline(saved().note(),
        tallies.entrySet().stream().map(e -> e.getValue().entry(e.getKey())).toList());
    Files.writeString(target.resolve("open-answer-long-baseline.json"),
        OpenAnswerCorpus.JSON.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(today) + "\n",
        StandardCharsets.UTF_8);
    System.out.println("[open-answer] informe de respuestas largas en " + target.toAbsolutePath() + "\n" + md);

    assertThat(md).contains(Variant.NOW.label).contains(Variant.TEACHER.label);
  }

  // Sacar el tope y bajar la aceptación según el largo tiene que mejorar el acuerdo sin aprobar más incorrectas.
  // Con más términos, alguna correcta corta puede quedar debajo del rechazo: se ve en el informe y la línea de
  // base frena si son más; los términos del docente la recuperan.
  @Test
  void withoutTheCapAndWithTheLengthThresholdItAgreesMoreAndApprovesNoMoreIncorrectAnswers() {
    Tally before = measure(Variant.BEFORE);
    Tally now = measure(Variant.NOW);

    assertThat(now.agreed()).as("acuerdo de v7 contra el de antes").isGreaterThan(before.agreed());
    assertThat(now.falseCorrect()).as("incorrectas como correctas en v7").hasSizeLessThanOrEqualTo(
        before.falseCorrect().size());
  }

  // Los términos del docente son lo que él decidió que importa: con sus sinónimos, las correctas con otras
  // palabras dejan de quedar abajo. Al ser menos y más precisos, una respuesta que los usa con las relaciones al
  // revés ("acelera las inserciones") puede salir correcta: es el límite del léxico, el docente revisa siempre y
  // la línea de base frena si aparecen más.
  @Test
  void theTeacherTermsAgreeMoreAndOnlyMissAnswersThatReverseTheRelations() {
    Tally now = measure(Variant.NOW);
    Tally teacher = measure(Variant.TEACHER);

    assertThat(teacher.agreed()).as("acuerdo con los términos del docente").isGreaterThan(now.agreed());
    assertThat(teacher.falseIncorrect()).as("correctas como incorrectas con los términos del docente").isEmpty();
    assertThat(teacher.agreedByKind().getOrDefault(Kind.CORRECT_SYNONYMS, 0))
        .as("correctas con sinónimos").isGreaterThan(now.agreedByKind().getOrDefault(Kind.CORRECT_SYNONYMS, 0));
    assertThat(teacher.falseCorrect()).as("solo las que usan los términos para afirmar algo falso")
        .allMatch(id -> kindOf(id) == Kind.INCORRECT_WITH_TERMS);
  }

  // Ninguna variante aprueba una respuesta negada ni una de otro tema.
  @Test
  void noVariantApprovesANegatedOrOffTopicAnswer() {
    for (Variant variant : Variant.values()) {
      assertThat(measure(variant).falseCorrect()).as(variant.label)
          .noneMatch(id -> kindOf(id) == Kind.INCORRECT_NEGATED || kindOf(id) == Kind.OFF_TOPIC);
    }
  }

  private static Kind kindOf(String caseId) {
    return CASES.stream().filter(c -> c.id().equals(caseId)).findFirst().orElseThrow().kind();
  }

  // Ninguna variante puede empeorar respecto de long-baseline.json sin que se vea en el PR.
  @Test
  void noVariantGetsWorseThanTheBaseline() throws Exception {
    Map<String, BaselineEntry> saved = saved().entries().stream()
        .collect(Collectors.toMap(BaselineEntry::scenario, Function.identity()));
    List<String> regressions = new ArrayList<>();
    all().forEach((variant, tally) -> {
      BaselineEntry baseline = saved.get(variant.key);
      if (baseline == null || baseline.total() != tally.total()) {
        regressions.add(variant.key + ": regenerar long-baseline.json");
      } else if (tally.agreed() < baseline.agreed() || tally.falseCorrect().size() > baseline.falseCorrect()) {
        regressions.add(variant.key + ": acuerdo " + tally.agreed() + " (base " + baseline.agreed()
            + "), incorrectas como correctas " + tally.falseCorrect().size() + " (base " + baseline.falseCorrect()
            + ")");
      }
    });

    assertThat(regressions).as("el corrector empeoró respecto de long/long-baseline.json").isEmpty();
  }

  @Test
  void everyQuestionHasALongModelAnswerTeacherTermsAndOneAnswerOfEachKind() {
    assertThat(QUESTIONS).hasSize(10);
    assertThat(CASES).hasSize(70).extracting(Case::id).doesNotHaveDuplicates()
        .allMatch(id -> id.matches("lg-\\d{3}"));
    Map<String, List<Case>> byQuestion = CASES.stream().collect(Collectors.groupingBy(Case::question));
    assertThat(byQuestion.keySet()).containsExactlyInAnyOrderElementsOf(QUESTIONS.keySet());
    byQuestion.forEach((question, cases) -> assertThat(cases).as(question).extracting(Case::kind)
        .containsExactlyInAnyOrder(Kind.values()));
    for (Case c : CASES) {
      assertThat(c.expectedLevel()).as(c.id()).isEqualTo(c.kind().expected());
      assertThat(c.notes()).as(c.id()).isNotBlank();
    }
    for (Question q : QUESTIONS.values()) {
      assertThat(q.keyTerms()).as(q.id()).isNotEmpty().allMatch(term -> !term.term().isBlank());
      assertThat(q.references()).as(q.id()).isNotEmpty();
      // Larga de verdad: con el tope de antes, sus términos no entraban todos.
      TermAnalyzer analyzer = new TermAnalyzer(LanguageDetector.forQuestion(q.statement(), q.referenceAnswer(),
          q.references()), LexicalCorpusReport.STEMMER);
      List<String> unlimited = KeyTerms.of(List.of(), q.referenceAnswer(), q.statement(),
          LexicalCorpusReport.RULES, analyzer);
      assertThat(unlimited).as(q.id()).hasSizeGreaterThan(KeyTerms.MAX_REFERENCE_TERMS);
    }
  }

  private static String markdown(Map<Variant, Tally> tallies) {
    StringBuilder md = new StringBuilder("# Corrector sin IA — respuestas modelo largas\n\n")
        .append("| Variante | Acuerdo | Incorrectas como correctas | Correctas como incorrectas |\n")
        .append("|---|---|---|---|\n");
    tallies.forEach((variant, t) -> md.append("| ").append(variant.label).append(" | ")
        .append(share(t.agreed(), t.total())).append(" | ").append(listed(t.falseCorrect())).append(" | ")
        .append(listed(t.falseIncorrect())).append(" |\n"));
    md.append("\n## Acuerdo por tipo de respuesta\n\n| Tipo |");
    tallies.keySet().forEach(variant -> md.append(' ').append(variant.label).append(" |"));
    md.append("\n|---|").append("---|".repeat(tallies.size())).append('\n');
    for (Kind kind : Kind.values()) {
      long total = CASES.stream().filter(c -> c.kind() == kind).count();
      md.append("| `").append(kind.name().toLowerCase(Locale.ROOT)).append("` |");
      tallies.values().forEach(t -> md.append(' ').append(t.agreedByKind().getOrDefault(kind, 0)).append(" de ")
          .append(total).append(" |"));
      md.append('\n');
    }
    md.append("\n## Cada caso\n\n| Caso | Tipo | Esperado |");
    tallies.keySet().forEach(variant -> md.append(' ').append(variant.key).append(" |"));
    md.append("\n|---|---|---|").append("---|".repeat(tallies.size())).append('\n');
    for (Case c : CASES) {
      md.append("| ").append(c.id()).append(" | ").append(c.kind().name().toLowerCase(Locale.ROOT)).append(" | ")
          .append(c.expectedLevel().name().toLowerCase(Locale.ROOT)).append(" |");
      for (Variant variant : tallies.keySet()) {
        md.append(' ').append(variant.suggest(QUESTIONS.get(c.question()), c.answer()).name()
            .toLowerCase(Locale.ROOT)).append(" |");
      }
      md.append('\n');
    }
    return md.toString();
  }

  private static String listed(List<String> ids) {
    return ids.isEmpty() ? "0" : ids.size() + " (" + String.join(", ", ids) + ")";
  }

  private static String share(int part, int total) {
    return String.format(Locale.ROOT, "%d de %d (%.0f %%)", part, total, total == 0 ? 0 : 100.0 * part / total);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.CorrectionCommandValidator.ValidCorrection;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageCorrector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTermsRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceMaterial;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermAnalyzer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// El camino sin IA de OpenAnswerCorrectionService: arma los términos clave,
// mide la cobertura y dice con qué reglas corrigió (registro 2026-11-19).
/** Corrección sin IA de una respuesta abierta y su versión. */
final class NoAiCorrector {

  private NoAiCorrector() { }

  // Lo que configura la cobertura: negación, peso y el ajuste de la aceptación
  // al largo de la respuesta modelo (registro 2026-11-19).
  /** @param negation si se mira la negación
   * @param termWeights si los términos pesan por su rareza
   * @param lengthAdjusted si la aceptación baja con el largo
   * @param longReferenceTerms desde cuántos términos baja
   * @param minLengthFactor lo menos que se exige de la aceptación */
  record Settings(boolean negation, boolean termWeights, boolean lengthAdjusted,
      int longReferenceTerms, double minLengthFactor) { }

  /** Cómo se leen la pregunta y la respuesta, cada una en su idioma.
   * @param question idioma y raíz de la pregunta
   * @param answer idioma y raíz de la respuesta */
  record Analyzers(TermAnalyzer question, TermAnalyzer answer) { }

  /** Lo que corrigió y si fue con los términos del docente.
   * @param verdict la sugerencia
   * @param coverage las reglas de cobertura con que se midió
   * @param teacherTerms si corrigió con los términos del docente */
  record Outcome(CorrectionVerdict verdict, CoverageRules coverage, boolean teacherTerms) { }

  // Con términos del docente que se puedan comparar, esos; si no, los
  // automáticos de la respuesta modelo o del material.
  /** @param valid pedido ya validado
   * @param reference material de la pregunta
   * @param rules reglas de los términos automáticos
   * @param analyzers idioma y raíz de la pregunta y de la respuesta
   * @param settings negación, peso y ajuste al largo
   * @return la sugerencia sin IA */
  static Outcome correct(ValidCorrection valid, ReferenceMaterial reference, KeyTermsRules rules,
      Analyzers analyzers, Settings settings) {
    KeyTerms.TeacherTerms teacher = KeyTerms.ofTeacher(valid.keyTerms(), analyzers.question());
    return teacher.keys().isEmpty()
        ? automatic(valid, reference, rules, analyzers.question(), analyzers.answer(), settings)
        : withTeacherTerms(valid, reference, teacher, analyzers.question(), analyzers.answer(), settings);
  }

  // Se compara por raíz, pero el docente ve las palabras del material. Con
  // respuesta modelo de muchos términos, la aceptación baja con el largo.
  private static Outcome automatic(ValidCorrection valid, ReferenceMaterial reference,
      KeyTermsRules rules, TermAnalyzer questionTerms, TermAnalyzer answerTerms,
      Settings settings) {
    List<String> keyTerms = KeyTerms.of(reference.fragments(), valid.referenceAnswer(),
        valid.questionStatement(), rules, questionTerms);
    Set<String> conditional =
        KeyTerms.statementTermsOf(keyTerms, valid.questionStatement(), rules, questionTerms);
    CoverageRules coverage = CoverageRules.of(settings.negation(), settings.termWeights(),
        valid.referenceAnswer(), reference.fragments(), keyTerms, questionTerms)
        .withStatementTerms(conditional);
    CoverageTolerance tolerance = settings.lengthAdjusted() && valid.referenceAnswer() != null
        ? valid.tolerance().forTermCount(keyTerms.size() - conditional.size(),
            settings.longReferenceTerms(), settings.minLengthFactor())
        : valid.tolerance();
    CorrectionVerdict verdict = CoverageCorrector.correct(
        valid.studentAnswer(), keyTerms, tolerance, answerTerms, coverage)
        .withTermsAs(questionTerms.surfaceForms(referenceTexts(valid, reference)));
    return new Outcome(verdict, coverage, false);
  }

  // Los términos del docente, con sus sinónimos y los umbrales de la pregunta
  // tal cual: los eligió él. El docente ve cada término como lo escribió.
  private static Outcome withTeacherTerms(ValidCorrection valid, ReferenceMaterial reference,
      KeyTerms.TeacherTerms teacher, TermAnalyzer questionTerms, TermAnalyzer answerTerms,
      Settings settings) {
    CoverageRules coverage = CoverageRules.of(settings.negation(), false, valid.referenceAnswer(),
        reference.fragments(), teacher.keys(), questionTerms)
        .withAlternatives(teacher.alternatives());
    CorrectionVerdict verdict = CoverageCorrector.correct(
        valid.studentAnswer(), teacher.keys(), valid.tolerance(), answerTerms, coverage)
        .withTermsAs(teacher.surface());
    return new Outcome(verdict, coverage, true);
  }

  // De dónde salen los términos clave: la respuesta modelo,
  // el material y, al final, el enunciado.
  private static List<String> referenceTexts(ValidCorrection valid, ReferenceMaterial reference) {
    List<String> texts = new ArrayList<>();
    if (valid.referenceAnswer() != null) {
      texts.add(valid.referenceAnswer());
    }
    texts.addAll(reference.fragments());
    texts.add(valid.questionStatement());
    return texts;
  }

  // v7 es v6 sin el tope y con la aceptación al largo; otra combinación suma
  // -unlimited o -length. Con los términos del docente suma -teacher.
  /** @param rules reglas de los términos automáticos
   * @param detect si se detectó el idioma
   * @param settings negación, peso y ajuste al largo
   * @param outcome lo que corrigió
   * @return la versión de las reglas que corrieron */
  static String version(KeyTermsRules rules, boolean detect, Settings settings, Outcome outcome) {
    String version = correctorVersion(rules, detect, outcome.coverage());
    boolean unlimited = rules.unlimitedReferenceTerms();
    String withLength;
    if (unlimited && settings.lengthAdjusted()) {
      withLength = OpenAnswerCorrectionService.NEGATION_CORRECTOR_VERSION.equals(version)
          ? OpenAnswerCorrectionService.LENGTH_CORRECTOR_VERSION
          : version.concat("-unlimited-length");
    } else {
      withLength = version.concat(unlimited ? "-unlimited" : "")
          .concat(settings.lengthAdjusted() ? "-length" : "");
    }
    return outcome.teacherTerms()
        ? withLength.concat(OpenAnswerCorrectionService.TEACHER_TERMS_SUFFIX) : withLength;
  }

  // v6 es v5 con la negación; otra combinación suma -neg y -weighted.
  private static String correctorVersion(KeyTermsRules rules, boolean detect,
      CoverageRules coverage) {
    String version = keyTermsVersion(rules, detect);
    if (coverage.negation()) {
      version = OpenAnswerCorrectionService.LANGUAGE_CORRECTOR_VERSION.equals(version)
          ? OpenAnswerCorrectionService.NEGATION_CORRECTOR_VERSION : version.concat("-neg");
    }
    return coverage.weights().isEmpty() ? version : version.concat("-weighted");
  }

  // v1, v2 y v5 solo con sus valores; otra combinación lleva los suyos en la
  // versión, para no mezclar reglas distintas al auditar por versión. v5 es
  // v2 con el idioma detectado, el stemmer y el enunciado condicional; sin
  // este último suma -nocov.
  private static String keyTermsVersion(KeyTermsRules rules, boolean detect) {
    if (!detect && rules.equals(
        KeyTermsRules.legacy(rules.maxFragmentTerms(), rules.statementTermsFirst()))) {
      return OpenAnswerCorrectionService.LEGACY_CORRECTOR_VERSION;
    }
    String base = detect
        ? OpenAnswerCorrectionService.LANGUAGE_CORRECTOR_VERSION
        : OpenAnswerCorrectionService.CORRECTOR_VERSION;
    boolean noCoverage = detect && rules.excludeStatementTerms() && !rules.statementTermsWhenCovered();
    if (rules.materialTermsWithReference() == 0 && rules.excludeStatementTerms() && !noCoverage) {
      return base;
    }
    return base + "-custom-m" + rules.materialTermsWithReference()
        + (rules.excludeStatementTerms() ? "-nostmt" : "-stmt") + (noCoverage ? "-nocov" : "");
  }
}

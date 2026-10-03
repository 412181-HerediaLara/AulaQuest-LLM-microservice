package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuración del generador teórico (`llm.generator.*`). Sin configurar
 * nada rigen los valores por defecto de {@link GeneratorLimits}.
 */
@Component
@ConfigurationProperties(prefix = "llm.generator")
public class GeneratorProperties {
  /** Máximo de preguntas por pedido. */
  private int maxQuestions;
  /** Máximo de documentos por pedido. */
  private int maxDocuments;
  /** Largo máximo del tema de foco. */
  private int maxFocusTopicChars;
  /** Largo máximo de las indicaciones libres. */
  private int maxInstructionsChars;
  /** Largo mínimo del enunciado. */
  private int statementMinChars;
  /** Largo máximo del enunciado. */
  private int statementMaxChars;
  /** Cantidad de opciones de la opción múltiple. */
  private int choiceOptions;
  /** Largo máximo de una opción. */
  private int optionMaxChars;
  /** Largo máximo de la respuesta de una palabra. */
  private int singleWordMaxChars;
  /** Largo mínimo de la respuesta guía de desarrollo. */
  private int essayAnswerMinChars;
  /** Largo máximo de la respuesta guía de desarrollo. */
  private int essayAnswerMaxChars;

  /** Crea las propiedades con los valores por defecto. */
  public GeneratorProperties() {
    this.maxQuestions = GeneratorLimits.DEFAULT_MAX_QUESTIONS;
    this.maxDocuments = GeneratorLimits.DEFAULT_MAX_DOCUMENTS;
    this.maxFocusTopicChars = GeneratorLimits.DEFAULT_MAX_FOCUS_TOPIC_CHARS;
    this.maxInstructionsChars = GeneratorLimits.DEFAULT_MAX_INSTRUCTIONS_CHARS;
    this.statementMinChars = GeneratorLimits.DEFAULT_STATEMENT_MIN_CHARS;
    this.statementMaxChars = GeneratorLimits.DEFAULT_STATEMENT_MAX_CHARS;
    this.choiceOptions = GeneratorLimits.DEFAULT_CHOICE_OPTIONS;
    this.optionMaxChars = GeneratorLimits.DEFAULT_OPTION_MAX_CHARS;
    this.singleWordMaxChars = GeneratorLimits.DEFAULT_SINGLE_WORD_MAX_CHARS;
    this.essayAnswerMinChars = GeneratorLimits.DEFAULT_ESSAY_ANSWER_MIN_CHARS;
    this.essayAnswerMaxChars = GeneratorLimits.DEFAULT_ESSAY_ANSWER_MAX_CHARS;
  }

  /** @return límites inmutables; falla si la configuración es incoherente */
  public GeneratorLimits limits() {
    return new GeneratorLimits(
        new GeneratorLimits.RequestLimits(
            maxQuestions, maxDocuments, maxFocusTopicChars, maxInstructionsChars),
        new GeneratorLimits.QuestionLimits(
            new GeneratorLimits.LengthRange(statementMinChars, statementMaxChars),
            new GeneratorLimits.LengthRange(essayAnswerMinChars, essayAnswerMaxChars),
            choiceOptions,
            optionMaxChars,
            singleWordMaxChars));
  }

  /** @param v máximo de preguntas por pedido */
  public void setMaxQuestions(int v) {
    this.maxQuestions = v;
  }

  /** @param v máximo de documentos por pedido */
  public void setMaxDocuments(int v) {
    this.maxDocuments = v;
  }

  /** @param v largo máximo del tema de foco */
  public void setMaxFocusTopicChars(int v) {
    this.maxFocusTopicChars = v;
  }

  /** @param v largo máximo de las indicaciones libres */
  public void setMaxInstructionsChars(int v) {
    this.maxInstructionsChars = v;
  }

  /** @param v largo mínimo del enunciado */
  public void setStatementMinChars(int v) {
    this.statementMinChars = v;
  }

  /** @param v largo máximo del enunciado */
  public void setStatementMaxChars(int v) {
    this.statementMaxChars = v;
  }

  /** @param v cantidad de opciones de la opción múltiple */
  public void setChoiceOptions(int v) {
    this.choiceOptions = v;
  }

  /** @param v largo máximo de una opción */
  public void setOptionMaxChars(int v) {
    this.optionMaxChars = v;
  }

  /** @param v largo máximo de la respuesta de una palabra */
  public void setSingleWordMaxChars(int v) {
    this.singleWordMaxChars = v;
  }

  /** @param v largo mínimo de la respuesta guía de desarrollo */
  public void setEssayAnswerMinChars(int v) {
    this.essayAnswerMinChars = v;
  }

  /** @param v largo máximo de la respuesta guía de desarrollo */
  public void setEssayAnswerMaxChars(int v) {
    this.essayAnswerMaxChars = v;
  }
}

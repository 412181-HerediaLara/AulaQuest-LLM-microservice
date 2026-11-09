package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HelpQuestionAnalyzerTest {

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "¿Y si me da error?|ERRORES",
      "¿Se puede deshacer?|ERRORES",
      "cómo elimino un umbral|PROCEDIMIENTO",
      "¿Cómo borro una cuenta?|PROCEDIMIENTO",
      "¿Cómo cambio el límite diario?|PROCEDIMIENTO",
      "¿Cuál es el límite máximo?|ERRORES",
      "No puedo eliminar el umbral|ERRORES",
      "¿Qué pasa si borro un umbral?|RESULTADO",
      "¿Qué pasa después de enviarla?|RESULTADO",
      "¿Dónde lo encuentro?|UBICACION",
      "¿Qué es un umbral?|LOGICA",
      "¿Qué necesito para crearlo?|LOGICA",
      "¿Cómo creo un umbral?|PROCEDIMIENTO",
      "pasos para configurar alertas|PROCEDIMIENTO",
  })
  void picksTheRequestedBlock(String message, HelpBlockType expected) {
    assertThat(HelpQuestionAnalyzer.analyze(message).block()).isEqualTo(expected);
  }

  @Test
  void noKeywordMeansNoRequestedBlock() {
    HelpQuestion question = HelpQuestionAnalyzer.analyze("umbrales de alerta");

    assertThat(question.block()).isNull();
    assertThat(question.exploration()).isFalse();
    assertThat(question.featureNumber()).isNull();
    assertThat(question.topicalWords()).isEqualTo(2);
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "¿Qué puedo hacer en monitoreo?",
      "¿Qué funcionalidades hay?",
      "Mostrame el índice",
      "¿Por dónde empiezo?",
  })
  void detectsExploration(String message) {
    assertThat(HelpQuestionAnalyzer.analyze(message).exploration()).isTrue();
  }

  @Test
  void extractsAFeatureNumberTypedByThePerson() {
    assertThat(HelpQuestionAnalyzer.analyze("la 12.2 por favor").featureNumber()).isEqualTo("12.2");
    assertThat(HelpQuestionAnalyzer.analyze("ver 3.10").featureNumber()).isEqualTo("3.10");
    assertThat(HelpQuestionAnalyzer.analyze("tengo 12 cursos").featureNumber()).isNull();
    assertThat(HelpQuestionAnalyzer.analyze("12.2").featureNumber()).isEqualTo("12.2");
    assertThat(HelpQuestionAnalyzer.analyze("¿Qué pasos tiene la funcionalidad 4.1?").featureNumber())
        .isEqualTo("4.1");
  }

  @Test
  void aDecimalInsideAQuestionIsNotAFeatureNumber() {
    assertThat(HelpQuestionAnalyzer.analyze("¿Cómo cargo 1.5 créditos?").featureNumber()).isNull();
    assertThat(HelpQuestionAnalyzer.analyze("¿Cómo ajusto el umbral a 0.35?").featureNumber()).isNull();
    assertThat(HelpQuestionAnalyzer.analyze("la versión 2.0 no anda").featureNumber()).isNull();
  }

  @Test
  void blankMessageHasNoWords() {
    assertThat(HelpQuestionAnalyzer.analyze("¿¡?!").topicalWords()).isZero();
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "¿Y si me da error?|0",
      "¿Se puede deshacer?|0",
      "¿Cómo lo elimino?|0",
      "¿Cómo lo configuro?|1",
      "¿Cómo creo un curso?|2",
      "¿Cómo elimino cursos?|1",
  })
  void countsOnlyTheWordsThatNameATopic(String message, int expected) {
    assertThat(HelpQuestionAnalyzer.analyze(message).topicalWords()).isEqualTo(expected);
  }
}

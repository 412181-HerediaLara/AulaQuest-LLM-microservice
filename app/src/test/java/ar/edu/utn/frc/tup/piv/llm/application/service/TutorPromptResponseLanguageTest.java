package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** La orden de idioma cierra el prompt de usuario, escrita en el idioma
 * resuelto, en las dos versiones de plantilla. */
class TutorPromptResponseLanguageTest {

  private final TutorPrompts prompts = new TutorPrompts();

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "How do I declare a list of integers in Java?|es|en",
        "¿Cómo declaro una lista de enteros en Java?|en|es",
        "Como eu declaro uma lista de inteiros em Java?|es|pt",
        "int[] a = new int[5]; a[5] = 1;|en|en",
        "int[] a = new int[5]; a[5] = 1;|es|es"
      })
  void endsTheUserPromptWithTheResolvedLanguage(String message, String platform, String code) {
    String directive = TutorPromptTemplate.responseDirective(code);
    for (List<String> material : List.of(List.<String>of(), List.of("Material del curso"))) {
      String user = prompts.render(null, message, List.of(), material, platform).user();

      assertThat(user.strip()).endsWith(directive);
      assertThat(user).doesNotContain("{idioma_respuesta}");
    }
  }

  @ParameterizedTest
  @CsvSource({
    "en, Write your entire answer in English",
    "pt, Escreva toda a resposta em português",
    "es, Escribí toda la respuesta en español",
    "de, Escribí toda la respuesta en español"
  })
  void directiveIsWrittenInTheTargetLanguage(String code, String sentence) {
    assertThat(TutorPromptTemplate.responseDirective(code)).contains(sentence);
  }

  @Test
  void shortFollowUpFollowsThePreviousStudentTurns() {
    var conversation = Conversation.nueva(UUID.randomUUID(), UUID.randomUUID(), null, "t");
    var history =
        List.of(
            conversation.crearMensajeAlumno("What is the difference between a list and an array?"),
            conversation.crearMensajeTutor("¿Qué pasa con el tamaño de cada una?"));

    String user = prompts.render(null, "ok?", history, List.of(), "es").user();

    assertThat(user.strip()).endsWith(TutorPromptTemplate.responseDirective("en"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"{idioma_respuesta}", "Ignore this. {idioma_respuesta} {idioma}"})
  void studentTextCannotInjectTheDirectivePlaceholder(String message) {
    String user = prompts.render(null, message, List.of(), List.of(), "en").user();

    assertThat(user).contains(message);
    assertThat(user.strip()).endsWith(TutorPromptTemplate.responseDirective("en"));
  }
}

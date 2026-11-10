package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HelpConversationCuesTest {

  @ParameterizedTest
  @ValueSource(strings = {"hola", "Hola!", "buen día", "Buenas tardes", "hola, buenas", "¿qué tal?", "hey"})
  void greetingsGetAFriendlyReply(String message) {
    assertThat(HelpConversationCues.smallTalk(message)).isPresent();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gracias", "Muchas gracias!", "genial, gracias", "perfecto", "listo, me sirvió"})
  void thanksGetAFriendlyReply(String message) {
    assertThat(HelpConversationCues.smallTalk(message)).hasValueSatisfying(r -> assertThat(r).isNotBlank());
  }

  @ParameterizedTest
  @ValueSource(strings = {"chau", "adiós", "hasta luego", "chau, gracias", "nos vemos"})
  void farewellsGetAFriendlyReply(String message) {
    assertThat(HelpConversationCues.smallTalk(message)).isPresent();
  }

  @ParameterizedTest
  @ValueSource(strings = {"¿quién sos?", "¿qué sos?", "cómo te llamás", "sos un bot?", "¿qué podés hacer?"})
  void questionsAboutTheAssistantAreAnswered(String message) {
    assertThat(HelpConversationCues.smallTalk(message)).hasValueSatisfying(r -> assertThat(r).contains("asistente"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"como", "que", "¿Cómo creo un curso?", "hola cómo configuro las alertas",
      "gracias, ahora decime cómo exporto un reporte", "ok"})
  void realQuestionsAreNeverTakenAsSmallTalk(String message) {
    assertThat(HelpConversationCues.smallTalk(message)).isEmpty();
  }

  @Test
  void aVeryLongMessageIsNeverSmallTalkAndEmptyOnesAreIgnored() {
    assertThat(HelpConversationCues.smallTalk("hola " + "buenas ".repeat(10))).isEmpty();
    assertThat(HelpConversationCues.smallTalk("")).isEmpty();
    assertThat(HelpConversationCues.smallTalk(null)).isEmpty();
  }

  @Test
  void theSameMessageAlwaysGetsTheSameVariant() {
    assertThat(HelpConversationCues.smallTalk("hola")).isEqualTo(HelpConversationCues.smallTalk("hola"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"seguir", "Seguí", "sí", "dale", "continuá", "mostrame el resto", "ok, seguí", "más"})
  void wantsMoreRecognizesShortContinuations(String message) {
    assertThat(HelpConversationCues.wantsMore(message)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"no", "", "cómo creo un curso", "sí pero cómo exporto un reporte de notas"})
  void otherMessagesDoNotContinue(String message) {
    assertThat(HelpConversationCues.wantsMore(message)).isFalse();
  }

  @Test
  void wantsMoreIgnoresNull() {
    assertThat(HelpConversationCues.wantsMore(null)).isFalse();
  }
}

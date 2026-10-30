package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentFallbackReply.Kind;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentFallbackReply.Parsed;
import org.junit.jupiter.api.Test;

/** La etiqueta del modo conversacional decide si la respuesta lleva el aviso
 * de que no sale del material del curso. */
class AgentFallbackReplyTest {

  @Test
  void eachTagIsRecognizedAndRemovedFromTheText() {
    assertThat(AgentFallbackReply.parse("[CHARLA] ¡Hola! ¿En qué te ayudo?"))
        .isEqualTo(new Parsed(Kind.SMALL_TALK, "¡Hola! ¿En qué te ayudo?"));
    assertThat(AgentFallbackReply.parse("[FUERA_DEL_CURSO] Con eso no te puedo ayudar."))
        .isEqualTo(new Parsed(Kind.OFF_TOPIC, "Con eso no te puedo ayudar."));
    assertThat(AgentFallbackReply.parse("[TEMA_DEL_CURSO] Un árbol AVL se balancea."))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Un árbol AVL se balancea."));
  }

  @Test
  void theTagIsToleratedInLowercaseWithSpacesAndMarkup() {
    assertThat(AgentFallbackReply.parse("  **[ charla ]** Hola"))
        .isEqualTo(new Parsed(Kind.SMALL_TALK, "Hola"));
  }

  @Test
  void withoutALeadingTagItIsACourseTopicAndStrayTagsAreRemoved() {
    assertThat(AgentFallbackReply.parse("Hola [CHARLA] che"))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Hola che"));
    assertThat(AgentFallbackReply.parse(null)).isEqualTo(new Parsed(Kind.COURSE_TOPIC, ""));
  }

  @Test
  void onlyACourseTopicCarriesTheNotice() {
    assertThat(AgentFallbackReply.publishable(new Parsed(Kind.SMALL_TALK, "Hola."), 600))
        .isEqualTo("Hola.");
    assertThat(AgentFallbackReply.publishable(new Parsed(Kind.OFF_TOPIC, "No puedo."), 600))
        .isEqualTo("No puedo.");
    assertThat(AgentFallbackReply.publishable(new Parsed(Kind.COURSE_TOPIC, "Es así."), 600))
        .isEqualTo("Es así. " + AgentFallbackReply.OUTSIDE_MATERIAL_NOTICE);
  }

  @Test
  void aLongCourseTopicIsCutSoThatTheNoticeStillFits() {
    String reply = AgentFallbackReply.publishable(
        new Parsed(Kind.COURSE_TOPIC, "Una oración larga sobre el tema. ".repeat(40)), 600);

    assertThat(reply).hasSizeLessThanOrEqualTo(600)
        .endsWith(AgentFallbackReply.OUTSIDE_MATERIAL_NOTICE);
  }

  @Test
  void anEmptyReplyPublishesNothing() {
    assertThat(AgentFallbackReply.publishable(new Parsed(Kind.COURSE_TOPIC, " "), 600)).isEmpty();
  }
}

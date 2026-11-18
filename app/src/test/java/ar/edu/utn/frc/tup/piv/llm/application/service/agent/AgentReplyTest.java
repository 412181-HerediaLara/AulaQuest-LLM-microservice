package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentReply.Kind;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentReply.Parsed;
import org.junit.jupiter.api.Test;

/** La etiqueta del agente conversacional dice de dónde sale la respuesta; el
 * código decide con eso las citas y el aviso de que no sale del material. */
class AgentReplyTest {

  @Test
  void eachTagIsRecognizedAndRemovedFromTheText() {
    assertThat(AgentReply.parse("[MATERIAL] Una pila es LIFO.", true))
        .isEqualTo(new Parsed(Kind.MATERIAL, "Una pila es LIFO."));
    assertThat(AgentReply.parse("[TEMA_DEL_CURSO] Un árbol AVL se balancea.", true))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Un árbol AVL se balancea."));
    assertThat(AgentReply.parse("[CHARLA] ¡Hola! ¿De qué tema querés hablar hoy?", false))
        .isEqualTo(new Parsed(Kind.SMALL_TALK, "¡Hola! ¿De qué tema querés hablar hoy?"));
    assertThat(AgentReply.parse("[FUERA_DEL_CURSO] Con eso no te puedo ayudar.", false))
        .isEqualTo(new Parsed(Kind.OFF_TOPIC, "Con eso no te puedo ayudar."));
  }

  @Test
  void theTagIsToleratedInLowercaseWithSpacesAndMarkup() {
    assertThat(AgentReply.parse("  **[ charla ]** Hola", false))
        .isEqualTo(new Parsed(Kind.SMALL_TALK, "Hola"));
  }

  @Test
  void withoutATagItComesFromTheMaterialOnlyWhenTheMaterialSupportsIt() {
    assertThat(AgentReply.parse("Una pila es LIFO.", true))
        .isEqualTo(new Parsed(Kind.MATERIAL, "Una pila es LIFO."));
    assertThat(AgentReply.parse("Hola [CHARLA] che", false))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Hola che"));
    assertThat(AgentReply.parse(null, false)).isEqualTo(new Parsed(Kind.COURSE_TOPIC, ""));
  }

  @Test
  void aMaterialTagWithoutSupportIsPublishedAsACourseTopic() {
    assertThat(AgentReply.parse("[MATERIAL] Java es un lenguaje.", false))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Java es un lenguaje."));
  }

  @Test
  void aMaterialTagCountsWithNearbyMaterialButAnUntaggedReplyNeedsSupport() {
    assertThat(AgentReply.parse("[MATERIAL] Un microservicio es chico.", false, true))
        .isEqualTo(new Parsed(Kind.MATERIAL, "Un microservicio es chico."));
    assertThat(AgentReply.parse("Un microservicio es chico.", false, true))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Un microservicio es chico."));
    assertThat(AgentReply.parse("[MATERIAL] Un microservicio es chico.", false, false))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "Un microservicio es chico."));
  }

  @Test
  void onlyACourseTopicCarriesTheNoticeAndLeavesRoomForIt() {
    assertThat(AgentReply.publishable(Kind.MATERIAL, "Es así.")).isEqualTo("Es así.");
    assertThat(AgentReply.publishable(Kind.SMALL_TALK, "Hola.")).isEqualTo("Hola.");
    assertThat(AgentReply.publishable(Kind.OFF_TOPIC, "No puedo.")).isEqualTo("No puedo.");
    assertThat(AgentReply.publishable(Kind.COURSE_TOPIC, "Es así."))
        .isEqualTo("Es así. " + AgentReply.OUTSIDE_MATERIAL_NOTICE);
    assertThat(AgentReply.bodyBudget(Kind.MATERIAL, 600)).isEqualTo(600);
    assertThat(AgentReply.bodyBudget(Kind.COURSE_TOPIC, 600) + 1
        + AgentReply.OUTSIDE_MATERIAL_NOTICE.length()).isEqualTo(600);
  }

  @Test
  void cleaningRemovesStrayTagsAndToleratesNull() {
    assertThat(AgentReply.clean("**[MATERIAL]** Corto.")).isEqualTo("Corto.");
    assertThat(AgentReply.clean(null)).isEmpty();
  }

  @Test
  void theNotebookHasItsOwnNoticeAndLeavesRoomForIt() {
    assertThat(AgentReply.publishable(Kind.COURSE_TOPIC, "No está.", true))
        .isEqualTo("No está. " + AgentReply.NOT_IN_SOURCES_NOTICE);
    assertThat(AgentReply.publishable(Kind.MATERIAL, "Es así.", true)).isEqualTo("Es así.");
    assertThat(AgentReply.bodyBudget(Kind.COURSE_TOPIC, 600, true) + 1
        + AgentReply.NOT_IN_SOURCES_NOTICE.length()).isEqualTo(600);
    assertThat(AgentReply.bodyBudget(Kind.MATERIAL, 600, true)).isEqualTo(600);
  }

  @Test
  void aSummaryIsRecognizedCitesItsMaterialAndWithoutMaterialIsACourseTopic() {
    assertThat(AgentReply.parse("[RESUMEN] ## Pilas\nUna pila es LIFO.", false, true))
        .isEqualTo(new Parsed(Kind.SUMMARY, "## Pilas\nUna pila es LIFO."));
    assertThat(AgentReply.parse("[RESUMEN] ## Grafos\nNo hay nada.", false, false))
        .isEqualTo(new Parsed(Kind.COURSE_TOPIC, "## Grafos\nNo hay nada."));
    assertThat(Kind.SUMMARY.cites()).isTrue();
    assertThat(Kind.MATERIAL.cites()).isTrue();
    assertThat(Kind.COURSE_TOPIC.cites()).isFalse();
    assertThat(AgentReply.publishable(Kind.SUMMARY, "## Pilas", true)).isEqualTo("## Pilas");
  }
}

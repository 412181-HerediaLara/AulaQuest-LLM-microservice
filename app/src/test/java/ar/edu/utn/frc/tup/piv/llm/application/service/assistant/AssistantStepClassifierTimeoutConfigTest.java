package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

/** The course tutor and the assistant each own the time of their intent classifier. */
class AssistantStepClassifierTimeoutConfigTest {
  private static Properties yaml() {
    var factory = new YamlPropertiesFactoryBean();
    factory.setResources(new ClassPathResource("application.yml"));
    return factory.getObject();
  }

  @Test
  void theCourseTutorKeepsItsOriginalTimeoutAndTheAssistantHasItsOwn() {
    var properties = yaml();

    assertThat(properties.getProperty("llm.tutor.intent-classifier.timeout-ms"))
        .isEqualTo("${LLM_TUTOR_INTENT_CLASSIFIER_TIMEOUT_MS:1500}");
    assertThat(properties.getProperty("llm.assistant.intent-classifier.timeout-ms"))
        .isEqualTo("${LLM_ASSISTANT_INTENT_CLASSIFIER_TIMEOUT_MS:2500}");
  }
}

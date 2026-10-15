package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Externalized Kafka binding for the required-resource consumer.
 * <p>The source topic has no default on purpose: the real Courses topic is not
 * confirmed yet, so an operator must provide {@code
 * llm.kafka.required-resources.topic} whenever Kafka is enabled. Without it the
 * consumer bean cannot be built and startup fails explicitly instead of
 * subscribing to an invented topic. */
@Configuration
@EnableConfigurationProperties(RequiredResourceKafkaConfiguration.Properties.class)
public class RequiredResourceKafkaConfiguration {
  /** Required-resource consumer binding.
   * @param topic source topic; required when Kafka is enabled
   * @param consumerGroup consumer group kept as deduplication metadata
   */
  @ConfigurationProperties(prefix = "llm.kafka.required-resources")
  public record Properties(String topic, String consumerGroup) {
    /** Defaults the consumer group when omitted; the topic stays unset. */
    public Properties {
      if (consumerGroup == null || consumerGroup.isBlank()) {
        consumerGroup = "llm-required-resources";
      }
    }
  }
}

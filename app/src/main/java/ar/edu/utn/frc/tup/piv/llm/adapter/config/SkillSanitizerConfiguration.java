package ar.edu.utn.frc.tup.piv.llm.adapter.config;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires external policy at the adapter boundary; the domain remains Spring-free. */
@Configuration
@EnableConfigurationProperties(SkillSanitizerProperties.class)
public class SkillSanitizerConfiguration {
  /** @param properties externalized sanitizer policy
   * @return domain sanitizer bean
   */
  @Bean
  public SkillMarkdownSanitizer skillMarkdownSanitizer(SkillSanitizerProperties properties) {
    return new SkillMarkdownSanitizer(
        new SkillMarkdownSanitizer.Policy(properties.maxBytes(), properties.dangerousPatterns()));
  }
}

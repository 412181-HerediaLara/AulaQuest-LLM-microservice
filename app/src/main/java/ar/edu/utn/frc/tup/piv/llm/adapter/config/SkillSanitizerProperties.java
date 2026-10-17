package ar.edu.utn.frc.tup.piv.llm.adapter.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Externalized policy for the domain Markdown sanitizer.
 * @param maxBytes maximum UTF-8 payload size
 * @param dangerousPatterns configurable dangerous-content regexes
 */
@ConfigurationProperties(prefix = "llm.skills.sanitizer")
public record SkillSanitizerProperties(long maxBytes, List<String> dangerousPatterns) {
}

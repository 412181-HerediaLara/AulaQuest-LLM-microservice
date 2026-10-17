package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Prevents the unauthenticated workbench identity from being enabled outside dev. */
@Component
public class WorkbenchProfileGuard {
  /** @param environment active Spring profiles
   * @param enabled whether local workbench identity is enabled */
  public WorkbenchProfileGuard(
      Environment environment, @Value("${llm.workbench.enabled:false}") boolean enabled) {
    if (enabled && !environment.acceptsProfiles(Profiles.of("dev"))) {
      throw new IllegalStateException("llm.workbench.enabled=true requires the dev profile");
    }
  }
}

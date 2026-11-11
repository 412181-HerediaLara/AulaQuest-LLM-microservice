package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Limits the unsigned bearer bypass to explicit local development. */
@Component
public class UnsignedBearerProfileGuard {
  /** @param environment active profiles
   * @param enabled whether unsigned bearer claims may authenticate requests */
  public UnsignedBearerProfileGuard(Environment environment,
      @Value("${app.security.trust-unsigned-bearer:false}") boolean enabled) {
    if (enabled && (!environment.acceptsProfiles(Profiles.of("dev"))
        || environment.acceptsProfiles(Profiles.of("prod")))) {
      throw new IllegalStateException(
          "app.security.trust-unsigned-bearer=true requires dev without prod");
    }
  }
}

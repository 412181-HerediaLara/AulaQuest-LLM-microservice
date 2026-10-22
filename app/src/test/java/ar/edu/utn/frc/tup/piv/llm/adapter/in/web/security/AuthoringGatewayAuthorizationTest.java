package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/** Authoring authorization must not inherit customized generator settings. */
class AuthoringGatewayAuthorizationTest {

  @Test
  void defaultsAreIndependentFromTheGeneratorTrustAndScope() {
    Constructor<?> constructor = AuthoringGatewayAuthorization.class.getDeclaredConstructors()[0];
    String[] values = Arrays.stream(constructor.getParameters())
        .map(parameter -> parameter.getAnnotation(Value.class))
        .map(Value::value)
        .toArray(String[]::new);

    assertThat(values).containsExactly(
        "${llm.authoring.trusted-service:practical-challenge-service}",
        "${llm.authoring.required-scope:llm.generator.manage}");
    assertThat(String.join(" ", values))
        .doesNotContain("llm.generator.trusted-service", "llm.generator.required-scope");
  }
}

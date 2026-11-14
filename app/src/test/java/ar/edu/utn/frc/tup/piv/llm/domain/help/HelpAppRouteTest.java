package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class HelpAppRouteTest {

  @ParameterizedTest
  @ValueSource(strings = {"/admin/alerts", "/", "/a-b/c.d", "/a~b/1"})
  void acceptsAppRoutes(String route) {
    assertThat(new HelpAppRoute(route).value()).isEqualTo(route);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "http://x", "//x", "javascript:x", "/a/../b", "/..", "/a b", "admin/alerts", "/a?x=1",
      "/a//b"})
  void rejectsAnythingThatIsNotAnAppRoute(String route) {
    assertThatThrownBy(() -> new HelpAppRoute(route)).isInstanceOf(HelpInvalidRouteException.class);
  }

  @Test
  void rejectsMoreThanTwoHundredCharacters() {
    assertThat(new HelpAppRoute("/" + "a".repeat(199)).value()).hasSize(200);
    assertThatThrownBy(() -> new HelpAppRoute("/" + "a".repeat(200))).isInstanceOf(HelpInvalidRouteException.class);
  }
}

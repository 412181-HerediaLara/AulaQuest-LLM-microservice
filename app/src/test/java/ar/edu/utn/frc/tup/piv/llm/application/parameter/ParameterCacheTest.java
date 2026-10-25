package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ParameterCacheTest {
  private static final String KEY = ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE;
  private final ParameterCache cache = new ParameterCache();

  @Test
  void withoutAValueTheFactoryDefaultApplies() {
    assertThat(cache.integer(KEY)).isEqualTo(15);
  }

  @Test
  void aHigherVersionReplacesAndALowerOrEqualOneDoesNot() {
    assertThat(cache.update(KEY, "20", 2)).isTrue();
    assertThat(cache.update(KEY, "30", 3)).isTrue();
    assertThat(cache.update(KEY, "99", 3)).isFalse();
    assertThat(cache.update(KEY, "99", 1)).isFalse();
    assertThat(cache.integer(KEY)).isEqualTo(30);
  }

  @Test
  void anInvalidTypeOrOutOfRangeValueFallsBackToTheDefault() {
    cache.update(KEY, "many", 1);
    assertThat(cache.integer(KEY)).isEqualTo(15);
    cache.update(KEY, "5000", 2);
    assertThat(cache.integer(KEY)).isEqualTo(15);
    cache.update(KEY, " 7 ", 3);
    assertThat(cache.integer(KEY)).isEqualTo(7);
  }

  @Test
  void publishedIsEmptyUntilAValidValueArrives() {
    assertThat(cache.published(KEY)).isEmpty();
    cache.update(KEY, "many", 1);
    assertThat(cache.published(KEY)).isEmpty();
    cache.update(KEY, "9", 2);
    assertThat(cache.published(KEY)).hasValue(9);
    assertThat(cache.published("t07.nope")).isEmpty();
  }

  @Test
  void anUnknownKeyOrANullValueIsIgnored() {
    assertThat(cache.update("t07.nope", "1", 1)).isFalse();
    assertThat(cache.update(KEY, null, 1)).isFalse();
    assertThat(cache.integer(KEY)).isEqualTo(15);
  }

  @Test
  void readingAnUndeclaredKeyIsAProgrammingError() {
    assertThatThrownBy(() -> cache.integer("t07.nope")).isInstanceOf(IllegalArgumentException.class);
  }
}

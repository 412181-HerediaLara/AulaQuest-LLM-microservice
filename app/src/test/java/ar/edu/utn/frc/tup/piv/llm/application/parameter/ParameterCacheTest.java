package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ParameterCacheTest {
  private static final String KEY = ParameterCatalog.CHAT_MAX_MESSAGES_PER_EXERCISE;
  private static final UUID ORG_A = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("bbbbbbbb-0000-4000-8000-00000000000b");
  private final ParameterCache cache = new ParameterCache();

  @Test
  void withoutAValueTheFactoryDefaultApplies() {
    assertThat(cache.integer(KEY)).isEqualTo(15);
  }

  @Test
  void aHigherVersionReplacesAndALowerOrEqualOneDoesNot() {
    assertThat(cache.update(null, KEY, "20", 2)).isTrue();
    assertThat(cache.update(null, KEY, "30", 3)).isTrue();
    assertThat(cache.update(null, KEY, "99", 3)).isFalse();
    assertThat(cache.update(null, KEY, "99", 1)).isFalse();
    assertThat(cache.integer(KEY)).isEqualTo(30);
  }

  @Test
  void anInvalidTypeOrOutOfRangeValueFallsBackToTheDefault() {
    cache.update(null, KEY, "many", 1);
    assertThat(cache.integer(KEY)).isEqualTo(15);
    cache.update(null, KEY, "5000", 2);
    assertThat(cache.integer(KEY)).isEqualTo(15);
    cache.update(null, KEY, " 7 ", 3);
    assertThat(cache.integer(KEY)).isEqualTo(7);
  }

  @Test
  void publishedIsEmptyUntilAValidValueArrives() {
    assertThat(cache.published(KEY)).isEmpty();
    cache.update(null, KEY, "many", 1);
    assertThat(cache.published(KEY)).isEmpty();
    cache.update(null, KEY, "9", 2);
    assertThat(cache.published(KEY)).hasValue(9);
    assertThat(cache.published("t07.nope")).isEmpty();
  }

  @Test
  void anUnknownKeyOrANullValueIsIgnored() {
    assertThat(cache.update(null, "t07.nope", "1", 1)).isFalse();
    assertThat(cache.update(null, KEY, null, 1)).isFalse();
    assertThat(cache.integer(KEY)).isEqualTo(15);
  }

  @Test
  void readingAnUndeclaredKeyIsAProgrammingError() {
    assertThatThrownBy(() -> cache.integer("t07.nope")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void eachOrganizationKeepsItsOwnValueAndVersionOrder() {
    assertThat(cache.update(ORG_A, KEY, "20", 5)).isTrue();
    assertThat(cache.update(ORG_B, KEY, "30", 1)).isTrue();
    assertThat(cache.update(ORG_A, KEY, "99", 4)).isFalse();

    assertThat(cache.published(ORG_A, KEY)).hasValue(20);
    assertThat(cache.published(ORG_B, KEY)).hasValue(30);
  }

  @Test
  void anOrganizationWithoutAValueSeesThePlatformDefaultThenTheCatalogOne() {
    assertThat(cache.published(ORG_A, KEY)).isEmpty();
    cache.update(null, KEY, "12", 1);
    cache.update(ORG_B, KEY, "40", 1);

    assertThat(cache.published(ORG_A, KEY)).hasValue(12);
    assertThat(cache.published(ORG_B, KEY)).hasValue(40);
    assertThat(cache.published(null, KEY)).hasValue(12);
  }

  @Test
  void thePublishedValueOfTheCurrentRequestComesFromItsOrganizationOnly() {
    var scope = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
    var scoped = new ParameterCache(scope);
    scoped.update(ORG_A, KEY, "20", 1);
    scoped.update(ORG_B, KEY, "30", 1);

    try (var ignored = scope.bindOrganization(ORG_A)) {
      assertThat(scoped.integer(KEY)).isEqualTo(20);
    }
    try (var ignored = scope.bindOrganization(ORG_B)) {
      assertThat(scoped.integer(KEY)).isEqualTo(30);
    }
    assertThat(scoped.integer(KEY)).isEqualTo(15);
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.NewProvider;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

/** Proveedores BYOK del catálogo contra Postgres: alta, baja lógica y unicidad por alcance. */
@Transactional
class ByokProviderRepositoryIT extends AbstractIntegrationIT {
  private static final Instant NOW = Instant.parse("2026-11-21T10:00:00Z");
  private static final String URL = "https://api.example-llm.test/v1";

  @Autowired private ByokProviderPort providers;

  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();

  private CatalogProvider add(UUID courseOrNull, String provider) {
    return providers.create(organization, new NewProvider(courseOrNull, provider, "Mi " + provider, URL, null), actor,
        NOW);
  }

  @Test
  void aProviderIsCreatedFoundAndListedByScope() {
    CatalogProvider org = add(null, "api-example-llm-test");
    CatalogProvider own = add(course, "other-host");
    add(UUID.randomUUID(), "foreign-course");

    assertThat(providers.find(organization, org.id())).contains(org);
    assertThat(providers.findActive(organization, null, "api-example-llm-test")).contains(org);
    assertThat(providers.findActive(organization, course, "api-example-llm-test")).isEmpty();
    assertThat(providers.listOrganization(organization)).containsExactly(org);
    assertThat(providers.listForCourse(organization, course)).containsExactlyInAnyOrder(org, own);
    assertThat(providers.existsActive(organization, "foreign-course")).isTrue();
    assertThat(providers.existsActive(UUID.randomUUID(), "api-example-llm-test")).isFalse();
    assertThat(providers.countOrganization(organization)).isEqualTo(1);
    assertThat(providers.countCourse(organization, course)).isEqualTo(1);
  }

  @Test
  void aLogicalRemovalHidesTheProviderAndFreesItsIdentifier() {
    CatalogProvider org = add(null, "api-example-llm-test");

    assertThat(providers.remove(organization, org.id(), NOW)).isTrue();
    assertThat(providers.remove(organization, org.id(), NOW)).isFalse();
    assertThat(providers.remove(UUID.randomUUID(), org.id(), NOW)).isFalse();

    assertThat(providers.find(organization, org.id())).isEmpty();
    assertThat(providers.existsActive(organization, "api-example-llm-test")).isFalse();
    assertThat(providers.countOrganization(organization)).isZero();
    assertThat(add(null, "api-example-llm-test").id()).isNotEqualTo(org.id());
    assertThat(jdbc.queryForObject("select removed_at is not null from llm.byok_provider where id = ?",
        Boolean.class, org.id())).isTrue();
  }

  @Test
  void theSameIdentifierMayLiveInTheOrganizationAndInACourse() {
    add(null, "api-example-llm-test");

    assertThat(add(course, "api-example-llm-test").courseCohortId()).isEqualTo(course);
  }

  @Test
  void aSecondActiveProviderInTheSameScopeIsRejected() {
    add(null, "api-example-llm-test");

    assertThatThrownBy(() -> add(null, "api-example-llm-test")).isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void aProviderNeedsAnHttpsUrlAndAValidIdentifier() {
    assertThatThrownBy(() -> providers.create(organization,
        new NewProvider(null, "plain", "Plain", "http://api.example.test", null), actor, NOW)).isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void aProviderIdentifierWithUppercaseIsRejected() {
    assertThatThrownBy(() -> providers.create(organization, new NewProvider(null, "Bad_Id", "Bad", URL, null), actor, NOW))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}

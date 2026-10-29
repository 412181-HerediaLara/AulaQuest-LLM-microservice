package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class CourseCallOrganizationTest {

  private static final UUID COHORT = UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000002");

  private final CourseOrganizationRegistry registry = mock(CourseOrganizationRegistry.class);

  @SuppressWarnings("unchecked")
  private CourseCallOrganization resolver(String multiOrgMode) {
    ObjectProvider<CourseOrganizationRegistry> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(registry);
    return new CourseCallOrganization(new OrganizationScopeContext(multiOrgMode), provider);
  }

  @Test
  void offModeNeverSuppliesAnOrganizationOutsideARequest() {
    CourseCallOrganization resolver = resolver("off");

    assertThat(resolver.forCourse(COHORT)).isEmpty();
  }

  @Test
  void outsideARequestTheRecordedOwnerOfTheCourseIsUsed() {
    when(registry.find(COHORT)).thenReturn(Optional.of(OWNER));

    assertThat(resolver("on").forCourse(COHORT)).contains(OWNER);
  }

  @Test
  void anUnknownOrUnreadableOwnerStatesNoOrganization() {
    when(registry.find(COHORT)).thenThrow(new IllegalStateException("db down"));

    assertThat(resolver("on").forCourse(COHORT)).isEmpty();
    assertThat(CourseCallOrganization.NONE.forCourse(COHORT)).isEmpty();
  }

  @Test
  void aServiceCallCannotProceedWithoutAnOrganization() {
    when(registry.find(COHORT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> resolver("on").requireForCourse(COHORT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Course organization is required");
    assertThatThrownBy(() -> CourseCallOrganization.NONE.requireForCourse(COHORT))
        .isInstanceOf(IllegalStateException.class);
  }
}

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
  private CourseCallOrganization resolver() {
    ObjectProvider<CourseOrganizationRegistry> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(registry);
    return new CourseCallOrganization(new OrganizationScopeContext(), provider);
  }

  @Test
  void outsideARequestTheRecordedOwnerOfTheCourseIsUsed() {
    when(registry.find(COHORT)).thenReturn(Optional.of(OWNER));

    assertThat(resolver().forCourse(COHORT)).contains(OWNER);
  }

  @Test
  void anUnreadableOwnerPropagatesTheFailure() {
    when(registry.find(COHORT)).thenThrow(new IllegalStateException("db down"));

    assertThatThrownBy(() -> resolver().forCourse(COHORT))
        .isInstanceOf(IllegalStateException.class);
    assertThat(CourseCallOrganization.NONE.forCourse(COHORT)).isEmpty();
  }
}

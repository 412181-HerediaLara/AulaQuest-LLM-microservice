package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Supplies the default test organization for integration requests to course-scoped routes. */
@TestConfiguration(proxyBeanMethods = false)
class TestCourseOwnershipConfiguration {

  @Bean
  @Primary
  CourseOwnershipPort testCourseOwnership() {
    return (courseId, organizationId) ->
        TestOrganization.ID.equals(organizationId)
            ? CourseOwnershipPort.Ownership.OWNED
            : CourseOwnershipPort.Ownership.NOT_OWNED;
  }
}

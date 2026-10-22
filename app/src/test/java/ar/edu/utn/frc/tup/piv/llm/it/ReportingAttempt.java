package ar.edu.utn.frc.tup.piv.llm.it;

import java.time.Instant;
import java.util.UUID;

/** Hecho sintético inmutable; permite variar una dimensión sin perder las demás. */
record ReportingAttempt(Instant at, UUID course, String provider, String domain, String scope,
    Boolean enabled, Integer input, Integer output, String cost, String outcome) {
  ReportingAttempt inCourse(UUID value) {
    return new ReportingAttempt(at, value, provider, domain, scope, enabled, input, output, cost, outcome);
  }

  ReportingAttempt provider(String value) {
    return new ReportingAttempt(at, course, value, domain, scope, enabled, input, output, cost, outcome);
  }

  ReportingAttempt domain(String value) {
    return new ReportingAttempt(at, course, provider, value, scope, enabled, input, output, cost, outcome);
  }

  ReportingAttempt scope(String value) {
    return new ReportingAttempt(at, course, provider, domain, value, enabled, input, output, cost, outcome);
  }

  ReportingAttempt mode(Boolean value) {
    return new ReportingAttempt(at, course, provider, domain, scope, value, input, output, cost, outcome);
  }

  ReportingAttempt tokens(Integer in, Integer out) {
    return new ReportingAttempt(at, course, provider, domain, scope, enabled, in, out, cost, outcome);
  }

  ReportingAttempt cost(String value) {
    return new ReportingAttempt(at, course, provider, domain, scope, enabled, input, output, value, outcome);
  }

  ReportingAttempt outcome(String value) {
    return new ReportingAttempt(at, course, provider, domain, scope, enabled, input, output, cost, value);
  }
}

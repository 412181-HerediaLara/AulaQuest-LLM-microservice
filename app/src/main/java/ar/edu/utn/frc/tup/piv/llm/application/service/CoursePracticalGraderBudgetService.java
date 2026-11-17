package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CoursePracticalGraderBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CoursePracticalGraderBudgetPort.CourseCap;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** An admin raises or lowers the practical grading budget of one course. Without an override the platform default
 * (cap and window) applies. */
@Service
public class CoursePracticalGraderBudgetService {
  /** NUMERIC(12,4) holds less than 10^8. */
  private static final BigDecimal MAX_CAP = new BigDecimal("100000000");
  /** Largest window an override can ask for, in days. */
  private static final int MAX_WINDOW_DAYS = 3650;

  /** Stored overrides. */
  private final CoursePracticalGraderBudgetPort overrides;
  /** Organization of the request. */
  private final OrganizationScopeContext organizations;
  /** Service clock. */
  private final Clock clock;
  /** Default cap per course in the window, in USD. */
  private final BigDecimal defaultCapUsd;
  /** Default window the spend of a course is summed over. */
  private final Duration defaultWindow;

  /** @param overridesParam stored overrides
   * @param organizationsParam organization of the request
   * @param clockParam service clock
   * @param defaultCapParam default cap per course, in USD
   * @param defaultWindowParam default window of the spend */
  public CoursePracticalGraderBudgetService(CoursePracticalGraderBudgetPort overridesParam,
      OrganizationScopeContext organizationsParam, Clock clockParam,
      @Value("${llm.inference.practical.budget.course-cap-usd:50}") BigDecimal defaultCapParam,
      @Value("${llm.inference.practical.budget.window:P30D}") Duration defaultWindowParam) {
    this.overrides = overridesParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
    this.defaultCapUsd = defaultCapParam;
    this.defaultWindow = defaultWindowParam;
  }

  /** @param course course already checked to belong to the organization of the request
   * @return the budget that rules in the course */
  public View view(UUID course) {
    var saved = overrides.find(organizations.requireOrganizationId(), course);
    return new View(saved.map(CourseCap::capUsd).orElse(defaultCapUsd),
        saved.map(CourseCap::windowDays).orElse((int) defaultWindow.toDays()), saved.isPresent(), defaultCapUsd,
        (int) defaultWindow.toDays());
  }

  /** @param course course already checked to belong to the organization of the request
   * @param capUsd new cap in USD; zero closes the course to grading with the organization key
   * @param windowDays days the spend is summed over
   * @param actor admin who changes it
   * @return the budget as it stays */
  public View replace(UUID course, BigDecimal capUsd, Integer windowDays, UUID actor) {
    if (capUsd == null || capUsd.signum() < 0 || capUsd.compareTo(MAX_CAP) >= 0) {
      throw CatalogCodes.unprocessable("cap_usd is not valid.", "cap_usd", CatalogCodes.VALIDATION_OUT_OF_RANGE,
          Map.of("min", 0, "max", MAX_CAP));
    }
    if (windowDays == null || windowDays < 1 || windowDays > MAX_WINDOW_DAYS) {
      throw CatalogCodes.unprocessable("window_days is not valid.", "window_days",
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", MAX_WINDOW_DAYS));
    }
    overrides.put(organizations.requireOrganizationId(), course, new CourseCap(capUsd, windowDays), actor,
        clock.instant());
    return view(course);
  }

  /** @param course course already checked to belong to the organization of the request
   * @return the budget that rules after dropping the override (the default) */
  public View reset(UUID course) {
    overrides.delete(organizations.requireOrganizationId(), course);
    return view(course);
  }

  /** @param capUsd cap that rules in the course, in USD
   * @param windowDays days the spend is summed over
   * @param overridden whether an admin saved it (false = platform default)
   * @param defaultCapUsd platform default cap
   * @param defaultWindowDays platform default window */
  public record View(BigDecimal capUsd, int windowDays, boolean overridden, BigDecimal defaultCapUsd,
      int defaultWindowDays) { }
}

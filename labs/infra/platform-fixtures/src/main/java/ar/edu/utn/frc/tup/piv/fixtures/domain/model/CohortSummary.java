package ar.edu.utn.frc.tup.piv.fixtures.domain.model;

import java.util.UUID;

public record CohortSummary(
    UUID cohortId,
    String courseCode,
    String courseName,
    String cohortName,
    String cohortStatus,
    CohortRole role) {
}

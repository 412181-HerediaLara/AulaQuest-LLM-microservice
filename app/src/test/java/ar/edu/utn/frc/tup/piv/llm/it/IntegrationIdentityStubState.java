package ar.edu.utn.frc.tup.piv.llm.it;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/** Shared mutable identity data for the lightweight HTTP stubs used by integration tests. */
final class IntegrationIdentityStubState {
  static final Set<UUID> COURSES = ConcurrentHashMap.newKeySet();
  static final Set<UUID> PROFESSOR_COURSES = ConcurrentHashMap.newKeySet();
  static final Set<UUID> READ_ONLY_COURSES = ConcurrentHashMap.newKeySet();
  static final Set<String> ADMIN_USERS = ConcurrentHashMap.newKeySet();

  private IntegrationIdentityStubState() {}

  static void reset() {
    COURSES.clear();
    PROFESSOR_COURSES.clear();
    READ_ONLY_COURSES.clear();
    ADMIN_USERS.clear();
  }
}

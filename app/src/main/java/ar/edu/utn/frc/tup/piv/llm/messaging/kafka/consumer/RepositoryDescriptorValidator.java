package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryUrl;
import java.util.regex.Pattern;

/** Valida el descriptor de un material REPOSITORY publicado por Cursos. */
final class RepositoryDescriptorValidator {

  /** Único proveedor admitido por el contrato. */
  private static final String GITHUB_PROVIDER = "GITHUB";

  /** Forma de un commit SHA de Git. */
  private static final Pattern COMMIT_SHA = Pattern.compile("^[0-9a-fA-F]{40}$");

  /** Longitud máxima de `rag_documents.file_name`. */
  private static final int MAX_FILE_NAME_LENGTH = 255;

  /** Longitud máxima de `license` en `rag_ingestion_jobs` y `rag_documents`. */
  private static final int MAX_LICENSE_LENGTH = 64;

  private RepositoryDescriptorValidator() { }

  /** @param descriptor campos del repositorio
   * @return el motivo de rechazo, o {@code null} si es válido */
  static String reject(RepositoryDescriptor descriptor) {
    try {
      RepositoryRef parsed = RepositoryUrl.parse(descriptor.url());
      if (!GITHUB_PROVIDER.equalsIgnoreCase(descriptor.provider())) {
        return "COURSE_MATERIAL_PUBLISHED con REPOSITORY sin provider GITHUB";
      }
      if (isBlank(descriptor.owner()) || isBlank(descriptor.repo())) {
        return "COURSE_MATERIAL_PUBLISHED con REPOSITORY sin owner/repo";
      }
      if (!parsed.owner().equalsIgnoreCase(descriptor.owner())
          || !parsed.repo().equalsIgnoreCase(descriptor.repo())) {
        return "COURSE_MATERIAL_PUBLISHED con repository distinto de la url";
      }
      if (isBlank(descriptor.commitSha())
          || !COMMIT_SHA.matcher(descriptor.commitSha()).matches()) {
        return "COURSE_MATERIAL_PUBLISHED con REPOSITORY sin commit_sha válido";
      }
      if (COMMIT_SHA.matcher(parsed.ref()).matches()
          && !parsed.ref().equalsIgnoreCase(descriptor.commitSha())) {
        return "COURSE_MATERIAL_PUBLISHED con commit_sha distinto de la url";
      }
      if (parsed.hasPath() && !isBlank(descriptor.path())
          && !parsed.path().equals(descriptor.path())) {
        return "COURSE_MATERIAL_PUBLISHED con path distinto de la url";
      }
      return rejectPath(parsed, descriptor);
    } catch (IllegalArgumentException invalid) {
      return "COURSE_MATERIAL_PUBLISHED con url de REPOSITORY fuera de GitHub";
    }
  }

  /** El listener arma la referencia con `commit_sha` y `repository.path`; se
   * valida acá para que un path inválido termine en dead-letter y no como
   * excepción dentro del listener.
   * @param parsed referencia leída de la url
   * @param descriptor campos del repositorio
   * @return el motivo de rechazo, o {@code null} si es válido */
  private static String rejectPath(RepositoryRef parsed, RepositoryDescriptor descriptor) {
    try {
      new RepositoryRef(parsed.owner(), parsed.repo(), descriptor.commitSha(),
          isBlank(descriptor.path()) ? parsed.path() : descriptor.path());
      return null;
    } catch (IllegalArgumentException invalid) {
      return "COURSE_MATERIAL_PUBLISHED con REPOSITORY y path inválido";
    }
  }

  /** @param url URL declarada
   * @return {@code true} si apunta a GitHub o a su almacenamiento de contenido */
  static boolean isGitHubUrl(String url) {
    try {
      String host = java.net.URI.create(url.trim()).getHost();
      if (host == null) {
        return false;
      }
      String lower = host.toLowerCase(java.util.Locale.ROOT);
      return "github.com".equals(lower)
          || lower.endsWith(".github.com")
          || lower.endsWith(".githubusercontent.com");
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  /** La licencia es opcional y nunca bloquea la indexación: una que no entra
   * en la columna se descarta en vez de hacer fallar el alta del trabajo.
   * @param license licencia declarada, o {@code null}
   * @return la licencia recortada, o {@code null} si falta o no entra */
  static String storableLicense(String license) {
    if (isBlank(license)) {
      return null;
    }
    String value = license.trim();
    return value.length() <= MAX_LICENSE_LENGTH ? value : null;
  }

  /** @param title título declarado, o vacío
   * @param fallback nombre de respaldo
   * @return el nombre para mostrar, recortado al máximo de la columna */
  static String displayName(String title, String fallback) {
    String value = isBlank(title) ? fallback : title.trim();
    return value.length() <= MAX_FILE_NAME_LENGTH
        ? value : value.substring(0, MAX_FILE_NAME_LENGTH);
  }

  /** @param value texto a evaluar
   * @return {@code true} si es nulo o vacío */
  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  record RepositoryDescriptor(
      String url,
      String provider,
      String owner,
      String repo,
      String ref,
      String commitSha,
      String path,
      String license) { }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.CredentialPage;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeySpend;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/** Página pedida del listado de credenciales del admin, ya validada.
 * @param page página desde cero
 * @param size filas por página
 * @param query texto buscado, recortado; vacío muestra todas
 * @param sort columna y dirección, ej. {@code remaining-desc} */
public record CredentialPageRequest(int page, int size, String query, String sort) {

  /** Máximo de filas por página. */
  public static final int MAX_PAGE_SIZE = 100;

  /** Máximo de caracteres de la búsqueda ({@code q}). */
  public static final int MAX_QUERY_LENGTH = 200;

  /** Orden por defecto: proveedor y nombre, ascendente. */
  public static final String DEFAULT_SORT = "key-asc";

  /** Valores admitidos de {@code sort}. */
  private static final List<String> SORTS = List.of(
      "key-asc", "key-desc", "funded-asc", "funded-desc", "consumed-asc", "consumed-desc",
      "remaining-asc", "remaining-desc", "periodSpent-asc", "periodSpent-desc",
      "lastMovement-asc", "lastMovement-desc");

  /** @param page página desde cero
   * @param size filas por página, 1 a {@value #MAX_PAGE_SIZE}
   * @param query texto buscado; nulo o blanco muestra todas
   * @param sort columna y dirección; nulo o blanco usa {@value #DEFAULT_SORT}
   * @return la página validada
   * @throws InvalidConsumptionParameterException si un parámetro no vale */
  public static CredentialPageRequest of(int page, int size, String query, String sort) {
    if (page < 0) {
      throw new InvalidConsumptionParameterException("page", "page no puede ser negativa");
    }
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new InvalidConsumptionParameterException("size", "size debe estar entre 1 y " + MAX_PAGE_SIZE);
    }
    String normalizedQuery = query == null ? "" : query.trim();
    if (normalizedQuery.length() > MAX_QUERY_LENGTH) {
      throw new InvalidConsumptionParameterException("q", "q admite hasta " + MAX_QUERY_LENGTH + " caracteres");
    }
    String normalizedSort = sort == null || sort.isBlank() ? DEFAULT_SORT : sort;
    if (!SORTS.contains(normalizedSort)) {
      throw new InvalidConsumptionParameterException("sort", "sort no es una columna ordenable");
    }
    return new CredentialPageRequest(page, size, normalizedQuery, normalizedSort);
  }

  /** Ordena y corta. Si la página pedida supera el total devuelve la última
   * válida, para que el backoffice nunca reciba una página vacía al cambiar
   * el tamaño de página.
   * @param items todas las filas que pasaron el filtro
   * @return la página con el total de ítems */
  public CredentialPage apply(List<KeySpend> items) {
    List<KeySpend> ordered = items.stream().sorted(order()).toList();
    int totalPages = (ordered.size() + size - 1) / size;
    int effectivePage = Math.min(page, Math.max(0, totalPages - 1));
    int start = (int) ((long) effectivePage * size);
    return new CredentialPage(ordered.subList(start, Math.min(start + size, ordered.size())), effectivePage,
        size, ordered.size());
  }

  private Comparator<KeySpend> order() {
    String[] parts = sort.split("-", 2);
    boolean descending = parts.length == 2 && "desc".equalsIgnoreCase(parts[1]);
    Comparator<KeySpend> tieBreak = Comparator
        .comparing((KeySpend item) -> item.balance().providerKey(), String.CASE_INSENSITIVE_ORDER)
        .thenComparing(item -> item.balance().displayName(), String.CASE_INSENSITIVE_ORDER)
        .thenComparing(item -> item.balance().credentialId());
    Comparator<KeySpend> primary = switch (parts[0]) {
      case "funded" -> Comparator.comparing(item -> item.balance().fundedUsd());
      case "consumed" -> Comparator.comparing(item -> item.balance().consumedUsd());
      case "remaining" -> Comparator.comparing(item -> item.balance().remainingUsd());
      case "periodSpent" -> Comparator.comparing(KeySpend::periodSpentUsd);
      case "lastMovement" -> Comparator.comparing(item -> item.balance().lastUpdate() == null
          ? Instant.MIN : item.balance().lastUpdate().createdAt());
      default -> tieBreak;
    };
    return (descending ? primary.reversed() : primary).thenComparing(tieBreak);
  }
}

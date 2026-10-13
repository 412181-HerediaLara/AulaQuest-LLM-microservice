import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { Severity } from '../moderation-api.service';
import {
  CorpusCase, CorpusCaseInput, CorpusCategory, CorpusContextMessage, CorpusSuggestions, Dataset, ModerationAdminApiService,
} from '../moderation-admin-api.service';
import { describeAdminProblem } from '../moderation-admin-problem';

export const PAGE_SIZE = 20;
/** The service wants at least 2 characters to suggest; with fewer, nothing is asked. */
export const SUGGEST_MIN_CHARS = 2;
const DEBOUNCE_MS = 250;
/** Sender id of a context message the ADMIN types from scratch; an existing one keeps the one it had. */
const NEW_CONTEXT_SENDER = 'a1';

/**
 * EP-08 / MOD-H13b — Corpus tab: lists the cases with filters and pages, shows the categories, suggests while the
 * ADMIN types, and adds, edits and deletes cases of the calibration set (only that set is editable). Every rule is
 * the service's: a refusal is shown beside the form and what the ADMIN typed is kept.
 */
@Component({
  selector: 'app-corpus-tab',
  imports: [],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './corpus-tab.component.html',
  styleUrl: './corpus-tab.component.scss',
})
export class CorpusTab {
  private readonly api = inject(ModerationAdminApiService);
  private suggestTimer: ReturnType<typeof setTimeout> | undefined;
  /** Sender ids of the context messages being edited, by position, so editing a text does not change who said it. */
  private contextSenders = new Map<number, string>();

  readonly severities: readonly Severity[] = ['LOW', 'MEDIUM', 'HIGH'];

  // list and filters
  readonly dataset = signal<Dataset | ''>('');
  readonly category = signal('');
  readonly severity = signal<Severity | ''>('');
  readonly page = signal(0);
  readonly cases = signal<CorpusCase[]>([]);
  readonly total = signal(0);
  readonly corpusVersion = signal<number | null>(null);
  readonly categories = signal<CorpusCategory[]>([]);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly pages = computed(() => Math.max(1, Math.ceil(this.total() / PAGE_SIZE)));

  // search
  readonly query = signal('');
  readonly suggestions = signal<CorpusSuggestions | null>(null);

  // form (create or edit)
  readonly formOpen = signal(false);
  readonly editingId = signal<string | null>(null);
  readonly formCandidate = signal('');
  readonly formContextMinus2 = signal('');
  readonly formContextMinus1 = signal('');
  readonly formContextPlus1 = signal('');
  readonly formCategory = signal('');
  readonly formSeverity = signal<Severity>('LOW');
  readonly formDoubtful = signal(false);
  readonly formNotes = signal('');
  readonly formReason = signal('');
  readonly saving = signal(false);
  readonly formError = signal<string | null>(null);

  // delete
  readonly deleting = signal<CorpusCase | null>(null);
  readonly deleteReason = signal('');
  readonly deletingNow = signal(false);
  readonly deleteError = signal<string | null>(null);

  constructor() {
    this.reload();
    this.loadCategories();
    inject(DestroyRef).onDestroy(() => clearTimeout(this.suggestTimer));
  }

  // ---- list ----

  reload(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.listCases({
      dataset: this.dataset() || undefined,
      category: this.category() || undefined,
      severity: this.severity() || undefined,
      page: this.page(),
      size: PAGE_SIZE,
    }).subscribe({
      next: (result) => {
        this.cases.set(result.items);
        this.total.set(result.total);
        this.corpusVersion.set(result.corpus_version);
        this.loading.set(false);
      },
      error: (err) => {
        this.loading.set(false);
        this.error.set(describeAdminProblem(err));
      },
    });
  }

  loadCategories(): void {
    this.api.categories().subscribe({
      next: (result) => this.categories.set(result.items),
      error: (err) => this.error.set(describeAdminProblem(err)),
    });
  }

  /** A filter changed: go back to the first page and ask again. */
  setFilter(filter: 'dataset' | 'category' | 'severity', value: string): void {
    if (filter === 'dataset') this.dataset.set(value as Dataset | '');
    if (filter === 'category') this.category.set(value);
    if (filter === 'severity') this.severity.set(value as Severity | '');
    this.page.set(0);
    this.reload();
  }

  goTo(page: number): void {
    if (page < 0 || page >= this.pages()) return;
    this.page.set(page);
    this.reload();
  }

  // ---- search ----

  /** Asks for suggestions after a short pause, and only from 2 characters on. */
  onQuery(value: string): void {
    this.query.set(value);
    clearTimeout(this.suggestTimer);
    if (value.trim().length < SUGGEST_MIN_CHARS) {
      this.suggestions.set(null);
      return;
    }
    this.suggestTimer = setTimeout(() => {
      this.api.suggest(value.trim()).subscribe({
        next: (result) => this.suggestions.set(result),
        error: (err) => this.error.set(describeAdminProblem(err)),
      });
    }, DEBOUNCE_MS);
  }

  /** A suggested category narrows the list to it; a suggested case narrows it to its set and category. */
  pickCategory(name: string): void {
    this.suggestions.set(null);
    this.setFilter('category', name);
  }

  pickCase(one: CorpusCaseSuggestion): void {
    this.suggestions.set(null);
    this.dataset.set(one.dataset);
    this.setFilter('category', one.category);
  }

  // ---- create and edit ----

  startCreate(): void {
    this.resetForm();
    this.formOpen.set(true);
  }

  startEdit(one: CorpusCase): void {
    this.resetForm();
    this.editingId.set(one.id);
    this.formCandidate.set(one.candidate);
    this.formCategory.set(one.category);
    this.formSeverity.set(one.expected_severity);
    this.formDoubtful.set(one.doubtful);
    this.formNotes.set(one.notes ?? '');
    for (const message of one.context) {
      this.contextSenders.set(message.position, message.sender_id);
      if (message.position === -2) this.formContextMinus2.set(message.text);
      if (message.position === -1) this.formContextMinus1.set(message.text);
      if (message.position === 1) this.formContextPlus1.set(message.text);
    }
    this.formOpen.set(true);
  }

  cancelForm(): void {
    this.resetForm();
  }

  /** Choosing a category sets its severity, as the service has it: the two must agree or the service refuses. */
  onCategory(name: string): void {
    this.formCategory.set(name);
    const known = this.categories().find((one) => one.category === name);
    if (known) this.formSeverity.set(known.severity);
  }

  save(): void {
    if (this.saving()) return;
    const problem = this.validate();
    if (problem) {
      this.formError.set(problem);
      return;
    }
    this.saving.set(true);
    this.formError.set(null);
    const body = this.body();
    const id = this.editingId();
    const call = id ? this.api.updateCase(id, body) : this.api.createCase(body);
    call.subscribe({
      next: (written) => {
        this.saving.set(false);
        this.notice.set(`Caso ${written.case.case_ref} guardado. Versión del corpus: ${written.corpus_version}.`);
        this.resetForm();
        this.reload();
        this.loadCategories();
      },
      error: (err) => {
        this.saving.set(false);
        this.formError.set(describeAdminProblem(err));
      },
    });
  }

  // ---- delete ----

  askDelete(one: CorpusCase): void {
    this.deleting.set(one);
    this.deleteReason.set('');
    this.deleteError.set(null);
  }

  cancelDelete(): void {
    this.deleting.set(null);
  }

  confirmDelete(): void {
    const target = this.deleting();
    if (!target || this.deletingNow()) return;
    if (!this.deleteReason().trim()) {
      this.deleteError.set('Escribí el motivo de la baja.');
      return;
    }
    this.deletingNow.set(true);
    this.deleteError.set(null);
    this.api.deleteCase(target.id, this.deleteReason().trim()).subscribe({
      next: (written) => {
        this.deletingNow.set(false);
        this.deleting.set(null);
        this.notice.set(`Caso ${target.case_ref} eliminado. Versión del corpus: ${written.corpus_version}.`);
        this.reload();
        this.loadCategories();
      },
      error: (err) => {
        this.deletingNow.set(false);
        this.deleteError.set(describeAdminProblem(err));
      },
    });
  }

  severityClass(value: Severity): string {
    return `tag tag-${value.toLowerCase()}`;
  }

  // ---- private ----

  private validate(): string | null {
    if (!this.formCandidate().trim()) return 'Escribí el mensaje candidato.';
    if (!this.formCategory()) return 'Elegí una categoría.';
    if (!this.formReason().trim()) return 'Escribí el motivo del cambio.';
    return null;
  }

  private body(): CorpusCaseInput {
    const context: CorpusContextMessage[] = [];
    this.addContext(context, -2, this.formContextMinus2());
    this.addContext(context, -1, this.formContextMinus1());
    this.addContext(context, 1, this.formContextPlus1());
    return {
      candidate: this.formCandidate().trim(),
      context,
      category: this.formCategory(),
      expected_severity: this.formSeverity(),
      expected_block: this.formSeverity() !== 'LOW',
      doubtful: this.formDoubtful(),
      notes: this.formNotes().trim() || undefined,
      reason: this.formReason().trim(),
    };
  }

  private addContext(into: CorpusContextMessage[], position: -2 | -1 | 1, text: string): void {
    if (!text.trim()) return;
    into.push({ position, sender_id: this.contextSenders.get(position) ?? NEW_CONTEXT_SENDER, text: text.trim() });
  }

  private resetForm(): void {
    this.formOpen.set(false);
    this.editingId.set(null);
    this.formCandidate.set('');
    this.formContextMinus2.set('');
    this.formContextMinus1.set('');
    this.formContextPlus1.set('');
    this.formCategory.set('');
    this.formSeverity.set('LOW');
    this.formDoubtful.set(false);
    this.formNotes.set('');
    this.formReason.set('');
    this.formError.set(null);
    this.contextSenders = new Map();
  }
}

/** One case suggested by the search box. */
export type CorpusCaseSuggestion = CorpusSuggestions['cases'][number];

import { ChangeDetectionStrategy, Component, ElementRef, inject, input, output } from '@angular/core';

/** One tab of the bar. */
export interface TabItem { id: string; label: string; }

/**
 * EP-08 / MOD-H13b — the tab bar of the console. It only says which tab was chosen: the page decides what to show.
 * It follows the keyboard pattern of a tablist: arrows move between tabs, Home and End jump to the first and the last.
 */
@Component({
  selector: 'app-console-tabs',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './console-tabs.component.html',
  styleUrl: './console-tabs.component.scss',
})
export class ConsoleTabs {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly tabs = input.required<readonly TabItem[]>();
  readonly active = input.required<string>();
  readonly selected = output<string>();

  onKey(event: KeyboardEvent): void {
    const items = this.tabs();
    const index = items.findIndex((one) => one.id === this.active());
    const last = items.length - 1;
    const next = event.key === 'ArrowRight' ? (index + 1) % items.length
      : event.key === 'ArrowLeft' ? (index + last) % items.length
      : event.key === 'Home' ? 0
      : event.key === 'End' ? last
      : -1;
    if (next < 0) return;
    event.preventDefault();
    this.selected.emit(items[next].id);
    // The chosen tab has tabindex -1 until the page updates `active`; it can still take focus from code.
    this.host.nativeElement.querySelector<HTMLElement>(`#tab-${items[next].id}`)?.focus();
  }
}

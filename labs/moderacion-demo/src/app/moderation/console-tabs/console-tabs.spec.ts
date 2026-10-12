import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ConsoleTabs } from './console-tabs';

const TABS = [{ id: 'console', label: 'Consola' }, { id: 'corpus', label: 'Corpus' }, { id: 'policy', label: 'Política' }];

describe('ConsoleTabs', () => {
  let fixture: ComponentFixture<ConsoleTabs>;
  let chosen: string[];

  async function render(active = 'console'): Promise<void> {
    await TestBed.configureTestingModule({ imports: [ConsoleTabs] }).compileComponents();
    fixture = TestBed.createComponent(ConsoleTabs);
    fixture.componentRef.setInput('tabs', TABS);
    fixture.componentRef.setInput('active', active);
    chosen = [];
    fixture.componentInstance.selected.subscribe((id) => chosen.push(id));
    fixture.detectChanges();
  }

  const buttons = () => Array.from((fixture.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('[role="tab"]'));
  /** Returns false when the component called preventDefault, as it does for the keys it uses. */
  const press = (key: string) => (fixture.nativeElement as HTMLElement).querySelector('[role="tablist"]')!
    .dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));

  afterEach(() => TestBed.resetTestingModule());

  it('marks the active tab with text and aria, and only that one is in the tab order', async () => {
    await render('corpus');
    expect(buttons().map((b) => b.getAttribute('aria-selected'))).toEqual(['false', 'true', 'false']);
    expect(buttons().map((b) => b.tabIndex)).toEqual([-1, 0, -1]);
    expect(buttons().map((b) => b.getAttribute('aria-controls'))).toEqual(['panel-console', 'panel-corpus', 'panel-policy']);
    expect(buttons().map((b) => b.textContent?.trim())).toEqual(['Consola', 'Corpus', 'Política']);
  });

  it('says which tab was clicked', async () => {
    await render();
    buttons()[2].click();
    expect(chosen).toEqual(['policy']);
  });

  it('moves with the arrows, wraps around, and jumps with Home and End', async () => {
    await render('console');
    press('ArrowRight');
    press('End');
    press('Home');
    expect(chosen).toEqual(['corpus', 'policy', 'console']);
    // From the first tab, ArrowLeft wraps to the last.
    expect(press('ArrowLeft')).toBe(false);
    expect(chosen.at(-1)).toBe('policy');
  });

  it('ignores any other key, so typing is never swallowed', async () => {
    await render();
    expect(press('a')).toBe(true);
    expect(chosen).toEqual([]);
  });

  it('moves the focus to the chosen tab', async () => {
    await render('console');
    press('ArrowRight');
    expect(document.activeElement).toBe(buttons()[1]);
  });
});

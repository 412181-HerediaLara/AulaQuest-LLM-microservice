import { signal, type WritableSignal } from '@angular/core';
import { TestBed, type ComponentFixture } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type {
  ContextBudgetEstimate,
  CourseSkillAttachment,
  EvaluatorSkillSummary,
  EvaluatorSkillVersion
} from '../models/skill.models';
import { CourseSkillsAttachmentPanelComponent } from '../ui/course-skills-attachment-panel.component';
import { SkillDetailDrawerComponent } from '../ui/skill-detail-drawer.component';
import { EvaluatorSkillStore } from '../data-access/skill.store';
import { SkillCatalogPageComponent } from './skill-catalog-page.component';

const summary = (key: string, tags: readonly string[] = [], favorite = false): EvaluatorSkillSummary => ({
  skillKey: key,
  name: `Skill ${key}`,
  description: `Descripción ${key}`,
  tags,
  isFavorite: favorite
});

const attachment = (key: string, isActive: boolean): CourseSkillAttachment => ({
  skillKey: key,
  name: `Skill ${key}`,
  description: `Descripción ${key}`,
  version: 1,
  isActive,
  tags: [],
  isFavorite: false
});

const version = (id: string, state: EvaluatorSkillVersion['state']): EvaluatorSkillVersion => ({
  skillVersionId: id,
  artifactId: `art-${id}`,
  skillKey: 'k1',
  name: 'Skill k1',
  description: 'd',
  version: 1,
  state,
  contentHash: 'h',
  contentMarkdown: '# md'
});

const estimate: ContextBudgetEstimate = {
  model: 'unknown',
  estimatedTokens: 10,
  limitTokens: 1000,
  components: {},
  exactTokenizer: false,
  withinLimit: true
};

interface Harness {
  catalog: WritableSignal<readonly EvaluatorSkillSummary[]>;
  courseSkills: WritableSignal<readonly CourseSkillAttachment[]>;
  loading: WritableSignal<boolean>;
  selectedSkillVersions: WritableSignal<readonly EvaluatorSkillVersion[]>;
  courseSkillsLoadFailed: WritableSignal<boolean>;
  error: WritableSignal<string | null>;
  loadCatalog: ReturnType<typeof vi.fn>;
  loadCourseSkills: ReturnType<typeof vi.fn>;
  selectSkill: ReturnType<typeof vi.fn>;
  transitionVersion: ReturnType<typeof vi.fn>;
  createSkillVersion: ReturnType<typeof vi.fn>;
  updateMetadata: ReturnType<typeof vi.fn>;
  cloneSkill: ReturnType<typeof vi.fn>;
  cloneVersion: ReturnType<typeof vi.fn>;
  updateCourseSkills: ReturnType<typeof vi.fn>;
  estimateContext: ReturnType<typeof vi.fn>;
  createSkill: ReturnType<typeof vi.fn>;
}

const flush = (): Promise<void> => new Promise((resolve) => setTimeout(resolve, 0));

function build(overrides: Partial<Harness> = {}) {
  const harness: Harness = {
    catalog: signal<readonly EvaluatorSkillSummary[]>([]),
    courseSkills: signal<readonly CourseSkillAttachment[]>([]),
    loading: signal(true),
    selectedSkillVersions: signal<readonly EvaluatorSkillVersion[]>([]),
    courseSkillsLoadFailed: signal(false),
    error: signal<string | null>(null),
    loadCatalog: vi.fn(() => Promise.resolve()),
    loadCourseSkills: vi.fn(() => Promise.resolve()),
    selectSkill: vi.fn(() => Promise.resolve()),
    transitionVersion: vi.fn(() => Promise.resolve()),
    createSkillVersion: vi.fn(() => Promise.resolve(version('new', 'UNDER_REVIEW'))),
    updateMetadata: vi.fn(() => Promise.resolve(version('v1', 'AVAILABLE'))),
    cloneSkill: vi.fn(() => Promise.resolve()),
    cloneVersion: vi.fn(() => Promise.resolve()),
    updateCourseSkills: vi.fn(() => Promise.resolve()),
    estimateContext: vi.fn(() => Promise.resolve(estimate)),
    createSkill: vi.fn(() => Promise.resolve(version('v1', 'AVAILABLE'))),
    ...overrides
  };

  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    imports: [SkillCatalogPageComponent],
    providers: [
      {
        provide: EvaluatorSkillStore,
        useValue: {
          catalog: harness.catalog.asReadonly(),
          courseSkills: harness.courseSkills.asReadonly(),
          contextEstimate: signal<ContextBudgetEstimate | null>(estimate).asReadonly(),
          loading: harness.loading.asReadonly(),
          selectedSkillVersions: harness.selectedSkillVersions.asReadonly(),
          courseSkillsLoadFailed: harness.courseSkillsLoadFailed.asReadonly(),
          error: harness.error.asReadonly(),
          loadCatalog: harness.loadCatalog,
          loadCourseSkills: harness.loadCourseSkills,
          selectSkill: harness.selectSkill,
          transitionVersion: harness.transitionVersion,
          createSkillVersion: harness.createSkillVersion,
          updateMetadata: harness.updateMetadata,
          cloneSkill: harness.cloneSkill,
          cloneVersion: harness.cloneVersion,
          updateCourseSkills: harness.updateCourseSkills,
          estimateContext: harness.estimateContext,
          createSkill: harness.createSkill
        }
      }
    ]
  });
  const fixture = TestBed.createComponent(SkillCatalogPageComponent);
  fixture.detectChanges();
  return {
    harness,
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

function setNativeValue(control: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement, value: string): void {
  control.value = value;
  control.dispatchEvent(new Event(control.tagName === 'SELECT' ? 'change' : 'input'));
}

function buttonByText(host: HTMLElement, text: string): HTMLElement {
  const buttons = Array.from(host.querySelectorAll('generic-button')) as HTMLElement[];
  const button = buttons.find((item) => (item.textContent ?? '').trim() === text);
  if (!button) throw new Error(`No se encontró el botón "${text}"`);
  return button;
}

const clipboardWriteText = vi.fn(() => Promise.resolve());

describe('SkillCatalogPageComponent', () => {
  beforeEach(() => {
    clipboardWriteText.mockReset();
    clipboardWriteText.mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText: clipboardWriteText }
    });
  });

  afterEach(() => TestBed.resetTestingModule());

  it('carga catálogo y asignaciones al iniciar y calcula el presupuesto con las skills activas', async () => {
    const { harness } = build();
    harness.catalog.set([summary('k1', ['a'])]);
    harness.courseSkills.set([attachment('k1', true), attachment('k2', false)]);

    await flush();
    harness.loading.set(false);

    expect(harness.loadCatalog).toHaveBeenCalledTimes(1);
    expect(harness.loadCourseSkills).toHaveBeenCalledTimes(1);
    expect(harness.estimateContext).toHaveBeenCalledWith({ k1: 'Descripción k1' });
  });

  it('tolera que falle la estimación de contexto', async () => {
    const estimateContext = vi.fn(() => Promise.reject(new Error('down')));
    const { harness } = build({ estimateContext });
    harness.courseSkills.set([attachment('k1', true)]);

    await flush();

    expect(estimateContext).toHaveBeenCalled();
  });

  it('muestra spinner, estado vacío y tarjetas filtradas por etiqueta', () => {
    const { harness, fixture, element } = build();

    expect(element.querySelector('.loading-state generic-spinner')).not.toBeNull();

    harness.loading.set(false);
    fixture.detectChanges();
    expect(element.querySelector('generic-empty-state')).not.toBeNull();

    harness.catalog.set([summary('k1', ['evaluacion'], true), summary('k2', ['seguridad'])]);
    fixture.detectChanges();

    const cards = Array.from(element.querySelectorAll('.catalog-grid .skill-card'));
    expect(cards).toHaveLength(2);
    expect(cards[0].querySelector('generic-badge')?.textContent).toContain('Skill frecuente');
    expect(element.querySelector('.catalog-view generic-select')).not.toBeNull();

    const select = element.querySelector('.catalog-view generic-select select') as HTMLSelectElement;
    setNativeValue(select, 'evaluacion');
    fixture.detectChanges();

    expect(component(fixture).filteredCatalog().map((item) => item.skillKey)).toEqual(['k1']);

    component(fixture).onSelectTag('');
    expect(component(fixture).selectedTag()).toBeNull();
  });

  it('abre el drawer de detalle y consulta las versiones de la skill', () => {
    const { harness, fixture, element } = build({
      selectedSkillVersions: signal<readonly EvaluatorSkillVersion[]>([version('v1', 'AVAILABLE')])
    });
    harness.catalog.set([summary('k1')]);
    harness.loading.set(false);
    fixture.detectChanges();

    buttonByText(element, 'Ver versiones y prompts').click();
    fixture.detectChanges();

    expect(component(fixture).selectedSkill()?.skillKey).toBe('k1');
    expect(component(fixture).drawerOpen()).toBe(true);
    expect(harness.selectSkill).toHaveBeenCalledWith('k1');
    expect(element.querySelector('wb-skill-detail-drawer')).not.toBeNull();
  });

  it('crea una skill desde el formulario y maneja ambos caminos del portapapeles', async () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    fixture.detectChanges();

    buttonByText(element, '+ Nuevo Skill').click();
    fixture.detectChanges();
    expect(element.querySelector('.create-skill-card')).not.toBeNull();

    buttonByText(element, 'Copiar prompt modelo').click();
    await flush();
    fixture.detectChanges();
    expect(component(fixture).guideMessage()).toContain('Copiado');
    expect(element.querySelector('.create-skill-card generic-callout')).not.toBeNull();

    clipboardWriteText.mockRejectedValueOnce(new Error('denied'));
    buttonByText(element, 'Copiar plantilla JSON').click();
    await flush();
    fixture.detectChanges();
    expect(component(fixture).guideMessage()).toContain('No se pudo copiar');

    const form = element.querySelector('.create-skill-card') as HTMLElement;
    buttonByText(form, 'Guardar Skill').click();
    expect(harness.createSkill).not.toHaveBeenCalled();

    setNativeValue(form.querySelector('generic-input input') as HTMLInputElement, 'Nueva skill');
    const textareas = Array.from(form.querySelectorAll('generic-textarea textarea')) as HTMLTextAreaElement[];
    setNativeValue(textareas[0], 'Descripción');
    setNativeValue(textareas[1], '# Prompt');
    buttonByText(form, 'Guardar Skill').click();
    await flush();
    fixture.detectChanges();

    expect(harness.createSkill).toHaveBeenCalledWith({
      name: 'Nueva skill',
      description: 'Descripción',
      contentMarkdown: '# Prompt'
    });
    expect(component(fixture).showCreateForm()).toBe(false);

    buttonByText(element, '+ Nuevo Skill').click();
    fixture.detectChanges();
    buttonByText(element.querySelector('.create-skill-card') as HTMLElement, 'Cancelar').click();
    expect(component(fixture).showCreateForm()).toBe(false);
  });

  it('tolera el fallo al crear una skill', async () => {
    const createSkill = vi.fn(() => Promise.reject(new Error('boom')));
    const { harness, fixture, element } = build({ createSkill });
    harness.loading.set(false);
    fixture.detectChanges();

    buttonByText(element, '+ Nuevo Skill').click();
    fixture.detectChanges();

    const form = element.querySelector('.create-skill-card') as HTMLElement;
    setNativeValue(form.querySelector('generic-input input') as HTMLInputElement, 'Skill rota');
    const textareas = Array.from(form.querySelectorAll('generic-textarea textarea')) as HTMLTextAreaElement[];
    setNativeValue(textareas[1], '# contenido');
    buttonByText(form, 'Guardar Skill').click();
    await flush();

    expect(createSkill).toHaveBeenCalled();
    expect(component(fixture).showCreateForm()).toBe(true);
  });

  it('cambia al tab de curso y propaga la selección y el guardado de asignaciones', async () => {
    const { harness, fixture, element } = build();
    harness.catalog.set([summary('k1')]);
    harness.courseSkills.set([attachment('k1', true)]);
    harness.loading.set(false);
    fixture.detectChanges();

    const courseTab = Array.from(element.querySelectorAll('generic-tabs button')).find((button) =>
      (button.textContent ?? '').includes('Asignación al Curso')
    ) as HTMLButtonElement;
    courseTab.click();
    fixture.detectChanges();

    const panelDebug = fixture.debugElement.query(By.directive(CourseSkillsAttachmentPanelComponent));
    expect(panelDebug).not.toBeNull();
    const panel = panelDebug.componentInstance as CourseSkillsAttachmentPanelComponent;

    panel.toggleKey('k2');
    await flush();
    expect(harness.estimateContext).toHaveBeenCalled();

    panel.onSave();
    await flush();
    expect(harness.updateCourseSkills).toHaveBeenCalledWith(['k1', 'k2']);
  });

  it('propaga todas las acciones del drawer al store', async () => {
    const { harness, fixture, element } = build({
      selectedSkillVersions: signal<readonly EvaluatorSkillVersion[]>([version('v1', 'UNDER_REVIEW')])
    });
    harness.catalog.set([summary('k1')]);
    harness.loading.set(false);
    fixture.detectChanges();

    buttonByText(element, 'Ver versiones y prompts').click();
    fixture.detectChanges();

    const drawer = fixture.debugElement.query(By.directive(SkillDetailDrawerComponent))
      .componentInstance as SkillDetailDrawerComponent;

    drawer.transitionReason.set('motivo');
    drawer.onTransition('v1', 'AVAILABLE');
    expect(harness.transitionVersion).toHaveBeenCalledWith('k1', 'v1', 'AVAILABLE', 'motivo');

    drawer.newVersionPrompt.set('# nueva');
    drawer.onSubmitNewVersion();
    expect(harness.createSkillVersion).toHaveBeenCalledWith('k1', { contentMarkdown: '# nueva' });

    drawer.openEditForm();
    drawer.editName.set('Editado');
    drawer.onSubmitEdit();
    expect(harness.updateMetadata).toHaveBeenCalledWith(
      'k1',
      { name: 'Editado', description: undefined, visibility: undefined },
      '1'
    );

    drawer.cloneTargetKey.set('nueva-clave');
    drawer.cloneTargetName.set('Nuevo');
    drawer.onSubmitClone();
    expect(harness.cloneSkill).toHaveBeenCalledWith('k1', { newSkillKey: 'nueva-clave', newName: 'Nuevo' });

    drawer.selectedVersion.set(version('v1', 'UNDER_REVIEW'));
    drawer.cloneVersionTargetKey.set('destino');
    drawer.onSubmitCloneVersion();
    expect(harness.cloneVersion).toHaveBeenCalledWith('v1', { targetSkillKey: 'destino' });

    drawer.onClose();
    await flush();
    expect(component(fixture).drawerOpen()).toBe(false);
  });
});

function component(fixture: ComponentFixture<SkillCatalogPageComponent>): SkillCatalogPageComponent {
  return fixture.componentInstance;
}

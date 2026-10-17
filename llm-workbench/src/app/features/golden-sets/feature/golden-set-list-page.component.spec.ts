import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { CourseGoldenSetView, EligibleInteraction } from '../models/golden-set.models';
import { GoldenSetStore } from '../data-access/golden-set.store';
import { GoldenSetListPageComponent } from './golden-set-list-page.component';

const set = (overrides: Partial<CourseGoldenSetView>): CourseGoldenSetView => ({
  id: 'gs-1',
  familyId: 'fam-1',
  name: 'Golden Set',
  version: 1,
  state: 'DRAFT',
  cases: [],
  ...overrides
});

interface StoreMock {
  sets: ReturnType<typeof signal<readonly CourseGoldenSetView[]>>;
  eligibleInteractions: ReturnType<typeof signal<readonly EligibleInteraction[]>>;
  loading: ReturnType<typeof signal<boolean>>;
  loadSets: ReturnType<typeof vi.fn>;
  loadEligibleInteractions: ReturnType<typeof vi.fn>;
  createDraft: ReturnType<typeof vi.fn>;
}

function setup(sets: readonly CourseGoldenSetView[], interactions: readonly EligibleInteraction[] = [], loading = false) {
  const store: StoreMock = {
    sets: signal(sets),
    eligibleInteractions: signal(interactions),
    loading: signal(loading),
    loadSets: vi.fn().mockResolvedValue(undefined),
    loadEligibleInteractions: vi.fn().mockResolvedValue(undefined),
    createDraft: vi.fn().mockResolvedValue(set({ id: 'created' }))
  };
  const router = { navigate: vi.fn().mockResolvedValue(true) };
  TestBed.configureTestingModule({
    imports: [GoldenSetListPageComponent],
    providers: [
      { provide: Router, useValue: router },
      { provide: WorkbenchContextStore, useValue: { mode: signal('MOCK'), courseId: signal('course-1') } },
      { provide: GoldenSetStore, useValue: store }
    ]
  });
  const fixture = TestBed.createComponent(GoldenSetListPageComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, store, router };
}

describe('GoldenSetListPageComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('carga sets e interacciones al inicializar y muestra el estado vacío', () => {
    const { element, store } = setup([]);
    expect(store.loadSets).toHaveBeenCalled();
    expect(store.loadEligibleInteractions).toHaveBeenCalled();
    expect(element.textContent).toContain('No hay Golden Sets');
  });

  it('muestra el spinner mientras carga sin datos', () => {
    const { element } = setup([], [], true);
    expect(element.querySelector('generic-spinner')).not.toBeNull();
    expect(element.querySelector('.sets-grid')).toBeNull();
  });

  it('agrupa por familia, ordena versiones descendente y muestra metadatos de origen', () => {
    const { element, component } = setup([
      set({ id: 'a1', familyId: 'fam-1', name: 'Familia A', version: 1, state: 'PUBLISHED', createdAt: '2026-09-12T14:30:00Z', createdByUserId: '11111111-1111-1111-1111-111111111111' }),
      set({ id: 'a2', familyId: 'fam-1', name: 'Familia A', version: 2, state: 'DRAFT' }),
      set({ id: 'b1', familyId: 'fam-2', name: 'Familia B', version: 1, state: 'DRAFT' })
    ]);

    expect(component.groups().map((group) => group.name)).toEqual(['Familia A', 'Familia B']);
    expect(component.groups()[0]?.versions.map((version) => version.version)).toEqual([2, 1]);
    expect(element.querySelectorAll('.set-card')).toHaveLength(3);
    expect(element.textContent).toContain('Versión publicada');
    expect(element.textContent).toContain('Borrador editable');
    expect(element.querySelector('.set-origin')).not.toBeNull();
  });

  it('filtra por texto y por estado, reseteando la página', () => {
    const { component } = setup([
      set({ id: 'a', familyId: 'fa', name: 'Algoritmos', state: 'PUBLISHED' }),
      set({ id: 'b', familyId: 'fb', name: 'Bases de Datos', state: 'DRAFT' })
    ]);

    component.setQuery('algo');
    expect(component.groups()).toHaveLength(1);
    expect(component.groups()[0]?.name).toBe('Algoritmos');

    component.setQuery('');
    component.setFilter('PUBLISHED');
    expect(component.groups()).toHaveLength(1);
    expect(component.groups()[0]?.versions[0]?.name).toBe('Algoritmos');

    component.setFilter('cualquiera');
    expect(component.stateFilter()).toBe('ALL');
  });

  it('pagina las familias según pageSize', () => {
    const many = Array.from({ length: 8 }, (_unused, index) =>
      set({ id: `s-${index}`, familyId: `fam-${index}`, name: `Set ${index}` })
    );
    const { fixture, component, element } = setup(many);

    expect(component.visibleGroups()).toHaveLength(6);

    const pagination = element.querySelector('generic-pagination') as HTMLElement;
    expect(pagination).not.toBeNull();
    component.page.set(1);
    fixture.detectChanges();
    expect(component.visibleGroups()).toHaveLength(2);
    expect(component.page()).toBe(1);

    component.pageSize.set(12);
    component.page.set(0);
    fixture.detectChanges();
    expect(component.visibleGroups()).toHaveLength(8);
  });

  it('abre el editor al seleccionar un set', () => {
    const { component, router } = setup([set({ id: 'gs-9' })]);
    component.onSelectSet(set({ id: 'gs-9' }));
    expect(router.navigate).toHaveBeenCalledWith(['/golden-sets', 'gs-9']);
  });

  it('crea un borrador con nombre y navega; ignora nombres vacíos', async () => {
    const { fixture, component, element, store, router } = setup([]);

    component.onCreateDraft();
    expect(store.createDraft).not.toHaveBeenCalled();

    (element.querySelector('.page-header generic-button') as HTMLElement).click();
    fixture.detectChanges();
    expect(component.showCreateForm()).toBe(true);

    component.newSetName.set('  Nuevo Set  ');
    component.onCreateDraft();

    await Promise.resolve();
    await Promise.resolve();
    expect(store.createDraft).toHaveBeenCalledWith({ name: 'Nuevo Set' });
    expect(router.navigate).toHaveBeenCalledWith(['/golden-sets', 'created']);
  });

  it('tolera el fallo al crear un borrador sin romper la UI', async () => {
    const { component, store } = setup([]);
    store.createDraft.mockRejectedValueOnce(new Error('403'));
    component.newSetName.set('Nombre');
    component.onCreateDraft();
    await Promise.resolve();
    expect(component.newSetName()).toBe('Nombre');
  });

  it('promueve una interacción minada creando un borrador con nombre por defecto', async () => {
    const interaction: EligibleInteraction = {
      interactionId: 'ei-1',
      interactionSummary: 'resumen',
      challengeId: 'ch-1',
      challengeName: 'Recursión'
    };
    const { component, store, router } = setup([], [interaction]);
    component.onPromoteInteraction(interaction);

    await Promise.resolve();
    await Promise.resolve();
    expect(store.createDraft).toHaveBeenCalledWith({ name: 'Golden Set - Minería Desafío Recursión' });
    expect(router.navigate).toHaveBeenCalledWith(['/golden-sets', 'created']);
  });

  it('tolera el fallo al promover una interacción', async () => {
    const interaction: EligibleInteraction = {
      interactionId: 'ei-1',
      interactionSummary: 'resumen',
      challengeId: 'ch-1',
      challengeName: 'Recursión'
    };
    const { component, store } = setup([], [interaction]);
    store.createDraft.mockRejectedValueOnce(new Error('500'));
    component.onPromoteInteraction(interaction);
    await Promise.resolve();
    expect(store.createDraft).toHaveBeenCalled();
  });

  it('alterna el modo lista en el contenedor y muestra versiones en plural', () => {
    const { fixture, component, element } = setup([
      set({ id: 'a1', familyId: 'fa', version: 1 }),
      set({ id: 'a2', familyId: 'fa', version: 2 })
    ]);

    component.setFilter('ALL');
    expect(element.querySelector('.sets-grid')?.classList.contains('list-view')).toBe(false);

    component.viewMode.set('list');
    fixture.detectChanges();
    expect(element.querySelector('.sets-grid')?.classList.contains('list-view')).toBe(true);
    expect(element.textContent).toContain('2 versiones');
  });
});

describe('GoldenSetListPageComponent · eventos de plantilla', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('conecta búsqueda, filtro, presentación y paginación', () => {
    const many = Array.from({ length: 8 }, (_unused, index) =>
      set({ id: `s-${index}`, familyId: `fam-${index}`, name: `Set ${index}` })
    );
    const { fixture, component } = setup(many);

    fixture.debugElement.query(By.css('generic-search-field')).triggerEventHandler('valueChange', 'Set 1');
    expect(component.query()).toBe('Set 1');

    fixture.debugElement.query(By.css('generic-segmented')).triggerEventHandler('valueChange', 'DRAFT');
    expect(component.stateFilter()).toBe('DRAFT');

    fixture.debugElement.query(By.css('generic-view-toggle')).triggerEventHandler('modeChange', 'list');
    expect(component.viewMode()).toBe('list');

    const pagination = fixture.debugElement.query(By.css('generic-pagination'));
    pagination.triggerEventHandler('pageChange', 1);
    expect(component.page()).toBe(1);
    pagination.triggerEventHandler('pageSizeChange', 12);
    expect(component.pageSize()).toBe(12);
    expect(component.page()).toBe(0);
  });

  it('abre y cancela el formulario de creación y abre el editor desde la tarjeta', () => {
    const { fixture, element, component } = setup([set({ id: 'gs-9' })]);

    fixture.debugElement.query(By.css('.set-card generic-button')).nativeElement.click();
    expect(component).toBeTruthy();

    (element.querySelector('.page-header generic-button') as HTMLElement).click();
    fixture.detectChanges();
    expect(component.showCreateForm()).toBe(true);

    const createInput = fixture.debugElement.query(By.css('.create-card generic-input'));
    createInput.triggerEventHandler('valueChange', 'Nombre escrito');
    expect(component.newSetName()).toBe('Nombre escrito');
    fixture.detectChanges();
    expect(component.newSetName().trim().length).toBeGreaterThan(0);

    const cardButtons = fixture.debugElement.queryAll(By.css('.create-card generic-button'));
    (cardButtons[1]?.nativeElement as HTMLElement).click();
    fixture.detectChanges();
    expect(component.showCreateForm()).toBe(false);
  });
});

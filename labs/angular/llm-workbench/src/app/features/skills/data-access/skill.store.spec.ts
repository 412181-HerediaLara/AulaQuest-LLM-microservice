import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type {
  CloneSkillLegacyRequest,
  CloneSkillVersionRequest,
  ContextBudgetEstimate,
  CourseSkillAttachment,
  CreateSkillRequest,
  CreateSkillVersionRequest,
  EvaluatorSkillSummary,
  EvaluatorSkillVersion,
  UpdateSkillMetadataRequest
} from '../models/skill.models';
import { EvaluatorSkillApiService } from './skill-api.service';
import { EvaluatorSkillStore } from './skill.store';

describe('EvaluatorSkillStore', () => {
  let store: EvaluatorSkillStore;
  let context: WorkbenchContextStore;
  let controller: HttpTestingController;

  const mockSummary: EvaluatorSkillSummary = {
    skillKey: 'rubric-checker',
    name: 'Verificador',
    description: 'Desc',
    tags: ['evaluacion'],
    isFavorite: true
  };

  const mockVersion: EvaluatorSkillVersion = {
    skillVersionId: 'ver-1',
    artifactId: 'art-1',
    skillKey: 'rubric-checker',
    name: 'Verificador',
    description: 'Desc',
    version: 1,
    state: 'AVAILABLE',
    contentHash: 'hash1',
    contentMarkdown: '# Prompt'
  };

  const mockCourseSkill: CourseSkillAttachment = {
    skillKey: 'rubric-checker',
    name: 'Verificador',
    description: 'Desc',
    version: 1,
    isActive: true,
    tags: ['evaluacion'],
    isFavorite: true
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        WorkbenchContextStore,
        EvaluatorSkillApiService,
        EvaluatorSkillStore
      ]
    });

    store = TestBed.inject(EvaluatorSkillStore);
    context = TestBed.inject(WorkbenchContextStore);
    controller = TestBed.inject(HttpTestingController);

    context.setCourseId('curso-skill-101');
  });

  afterEach(() => {
    controller.verify();
  });

  it('inicia con estado vacío', () => {
    expect(store.catalog()).toEqual([]);
    expect(store.selectedSkillVersions()).toEqual([]);
    expect(store.courseSkills()).toEqual([]);
    expect(store.favoriteSkills()).toEqual([]);
    expect(store.contextEstimate()).toBeNull();
    expect(store.loading()).toBe(false);
    expect(store.error()).toBeNull();
  });

  it('loadCatalog carga el catálogo y actualiza favoriteSkills', async () => {
    const nonFav: EvaluatorSkillSummary = {
      ...mockSummary,
      skillKey: 'other-skill',
      isFavorite: false
    };

    const promise = store.loadCatalog();
    expect(store.loading()).toBe(true);

    const req = controller.expectOne((r) => r.url.endsWith('/evaluator-skills'));
    req.flush([mockSummary, nonFav]);

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.catalog().length).toBe(2);
    expect(store.favoriteSkills()).toEqual([mockSummary]);
    expect(store.error()).toBeNull();
  });

  it('loadCourseSkills carga las skills asociadas al curso del contexto', async () => {
    const promise = store.loadCourseSkills();

    const req = controller.expectOne((r) =>
      r.url.endsWith('/courses/curso-skill-101/evaluator-skills')
    );
    req.flush([mockCourseSkill]);

    await promise;

    expect(store.courseSkills()).toEqual([mockCourseSkill]);
  });

  it('preserva las asignaciones y bloquea su reemplazo si falla la recarga', async () => {
    const firstLoad = store.loadCourseSkills();
    controller.expectOne((r) => r.url.endsWith('/courses/curso-skill-101/evaluator-skills')).flush([mockCourseSkill]);
    await firstLoad;

    const failedLoad = store.loadCourseSkills();
    controller.expectOne((r) => r.url.endsWith('/courses/curso-skill-101/evaluator-skills'))
      .flush({ detail: 'unavailable' }, { status: 503, statusText: 'Service Unavailable' });
    await failedLoad;

    expect(store.courseSkills()).toEqual([mockCourseSkill]);
    expect(store.courseSkillsLoadFailed()).toBe(true);
    expect(store.error()).toContain('Reintentá antes de guardar');
  });

  it('selectSkill carga las versiones de una clave específica', async () => {
    const promise = store.selectSkill('rubric-checker');

    const req = controller.expectOne((r) =>
      r.url.endsWith('/evaluator-skills/rubric-checker/versions')
    );
    req.flush([mockVersion]);

    await promise;

    expect(store.selectedSkillVersions()).toEqual([mockVersion]);
  });

  it('createSkill crea una skill y recarga el catálogo', async () => {
    const request: CreateSkillRequest = {
      name: 'Nueva Skill',
      contentMarkdown: '# Nueva'
    };

    const promise = store.createSkill(request);

    const reqCreate = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills') && req.method === 'POST'
    );
    reqCreate.flush(mockVersion);

    await Promise.resolve();

    const reqCatalog = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills') && req.method === 'GET'
    );
    reqCatalog.flush([mockSummary]);

    const result = await promise;

    expect(result).toEqual(mockVersion);
    expect(store.catalog()).toEqual([mockSummary]);
  });

  it('createSkillVersion crea una versión y actualiza la selección', async () => {
    const request: CreateSkillVersionRequest = {
      contentMarkdown: '# Ver 2'
    };

    const promise = store.createSkillVersion('rubric-checker', request);

    const reqCreate = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills/rubric-checker/versions') && req.method === 'POST'
    );
    const ver2: EvaluatorSkillVersion = { ...mockVersion, version: 2 };
    reqCreate.flush(ver2);

    await Promise.resolve();

    const reqSelect = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills/rubric-checker/versions') && req.method === 'GET'
    );
    reqSelect.flush([mockVersion, ver2]);

    const result = await promise;

    expect(result).toEqual(ver2);
    expect(store.selectedSkillVersions()).toEqual([mockVersion, ver2]);
  });

  it('transitionVersion ejecuta la transición y refresca selección y catálogo', async () => {
    const promise = store.transitionVersion('rubric-checker', 'ver-1', 'ARCHIVED', 'Obsoleto');

    const reqTrans = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skill-versions/ver-1/transitions') && req.method === 'POST'
    );
    expect(reqTrans.request.body).toEqual({ target: 'ARCHIVED', reason: 'Obsoleto' });
    reqTrans.flush({ ...mockVersion, state: 'ARCHIVED' });

    await Promise.resolve();

    const reqSelect = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills/rubric-checker/versions') && req.method === 'GET'
    );
    reqSelect.flush([{ ...mockVersion, state: 'ARCHIVED' }]);

    await Promise.resolve();
    await Promise.resolve();

    const reqCatalog = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills') && req.method === 'GET'
    );
    reqCatalog.flush([mockSummary]);

    await promise;

    expect(store.selectedSkillVersions()[0].state).toBe('ARCHIVED');
  });

  it('updateMetadata actualiza metadata y refresca selección y catálogo', async () => {
    const reqUpdate: UpdateSkillMetadataRequest = {
      name: 'Nuevo Nombre'
    };

    const promise = store.updateMetadata('rubric-checker', reqUpdate, 'rev-1');

    const reqPatch = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills/rubric-checker') && req.method === 'PATCH'
    );
    expect(reqPatch.request.headers.get('If-Match')).toBe('rev-1');
    reqPatch.flush({ ...mockVersion, name: 'Nuevo Nombre' });

    await Promise.resolve();

    const reqSelect = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills/rubric-checker/versions') && req.method === 'GET'
    );
    reqSelect.flush([{ ...mockVersion, name: 'Nuevo Nombre' }]);

    await Promise.resolve();
    await Promise.resolve();

    const reqCatalog = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills') && req.method === 'GET'
    );
    reqCatalog.flush([{ ...mockSummary, name: 'Nuevo Nombre' }]);

    const res = await promise;

    expect(res.name).toBe('Nuevo Nombre');
  });

  it('cloneSkill clona por clave legacy y refresca el catálogo', async () => {
    const reqDto: CloneSkillLegacyRequest = {
      newSkillKey: 'cloned-legacy',
      newName: 'Cloned'
    };

    const promise = store.cloneSkill('rubric-checker', reqDto);

    const reqPost = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills/rubric-checker/clones') && req.method === 'POST'
    );
    expect(reqPost.request.body).toEqual(reqDto);
    reqPost.flush({});

    await Promise.resolve();

    const reqCatalog = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills') && req.method === 'GET'
    );
    reqCatalog.flush([mockSummary, { ...mockSummary, skillKey: 'cloned-legacy' }]);

    await promise;

    expect(store.catalog().length).toBe(2);
  });

  it('cloneVersion clona por versión exacta y refresca el catálogo', async () => {
    const reqDto: CloneSkillVersionRequest = {
      targetSkillKey: 'cloned-from-ver1'
    };

    const promise = store.cloneVersion('ver-1', reqDto);

    const reqPost = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skill-versions/ver-1/clones') && req.method === 'POST'
    );
    expect(reqPost.request.body).toEqual(reqDto);
    reqPost.flush({ ...mockVersion, skillKey: 'cloned-from-ver1' });

    await Promise.resolve();

    const reqCatalog = controller.expectOne((req) =>
      req.url.endsWith('/evaluator-skills') && req.method === 'GET'
    );
    reqCatalog.flush([mockSummary, { ...mockSummary, skillKey: 'cloned-from-ver1' }]);

    await promise;

    expect(store.catalog().length).toBe(2);
  });

  it('updateCourseSkills actualiza y recarga las skills del curso', async () => {
    const promise = store.updateCourseSkills(['rubric-checker']);

    const reqPut = controller.expectOne((req) =>
      req.url.endsWith('/courses/curso-skill-101/evaluator-skills') && req.method === 'PUT'
    );
    expect(reqPut.request.body).toEqual({ activeSkillKeys: ['rubric-checker'] });
    reqPut.flush(null);

    await Promise.resolve();

    const reqGet = controller.expectOne((req) =>
      req.url.endsWith('/courses/curso-skill-101/evaluator-skills') && req.method === 'GET'
    );
    reqGet.flush([mockCourseSkill]);

    await promise;

    expect(store.courseSkills()).toEqual([mockCourseSkill]);
  });

  it('estimateContext calcula presupuesto de contexto y actualiza contextEstimate', async () => {
    const components = { systemPrompt: 'Sys' };
    const mockEstimate: ContextBudgetEstimate = {
      model: 'unknown',
      estimatedTokens: 100,
      limitTokens: 8000,
      components: { systemPrompt: 100 },
      exactTokenizer: false,
      withinLimit: true
    };

    const promise = store.estimateContext(components);

    const req = controller.expectOne((req) =>
      req.url.includes('/evaluator-skill-context/estimate?model=unknown') && req.method === 'POST'
    );
    expect(req.request.body).toEqual(components);
    req.flush(mockEstimate);

    const res = await promise;

    expect(res).toEqual(mockEstimate);
    expect(store.contextEstimate()).toEqual(mockEstimate);
  });

  it('registra el error y apaga el loading cuando falla loadCatalog', async () => {
    const promise = store.loadCatalog();
    expect(store.loading()).toBe(true);

    controller
      .expectOne((r) => r.url.endsWith('/evaluator-skills'))
      .flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });

    await promise;

    expect(store.loading()).toBe(false);
    expect(store.error()).toBeTruthy();
  });

  it('registra un error específico cuando falla selectSkill', async () => {
    const promise = store.selectSkill('missing-skill');

    controller
      .expectOne((r) => r.url.endsWith('/evaluator-skills/missing-skill/versions'))
      .flush({ detail: 'not found' }, { status: 404, statusText: 'Not Found' });

    await promise;

    expect(store.error()).toContain('No se pudieron cargar las versiones de missing-skill');
    expect(store.loading()).toBe(false);
  });
});

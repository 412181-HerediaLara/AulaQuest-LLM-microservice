const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const {parseQueries, loadQueries, bindSynthetic} = require('./b8-benchmark-queries.cjs');

const fixture = '-- name: buyer-order\nselect ?,?,?;\n-- name: global\nselect ?,?,?;';

test('canonical artifact provides both queries and binds only the three synthetic identities', () => {
  const queries = loadQueries(path.join(__dirname, '../docs/registro/evidencia-b8-rendimiento/queries.sql'));
  for (const query of Object.values(queries)) {
    const bound = bindSynthetic(query);
    assert.ok(bound.includes("o.organization_id=md5('org')::uuid"));
    assert.ok(bound.includes("o.caller_service='synthetic-market'"));
    assert.ok(bound.includes("o.order_reference='order:1'"));
    assert.ok(!bound.includes('?'));
  }
});

test('missing, unknown or duplicate query names fail instead of choosing another statement', () => {
  for (const source of [fixture.split('-- name: global')[0], fixture.replace('global', 'other'),
    fixture.replace('global', 'buyer-order'), `select 1;\n${fixture}`]) {
    assert.throws(() => parseQueries(source));
  }
});

test('extra statements, missing terminators and wrong parameter counts fail before Docker', () => {
  for (const source of [fixture.replace('select ?,?,?;', 'select ?,?,?; select 1;'),
    fixture.slice(0, -1), fixture.replace('select ?,?,?;', 'select ?,?;')]) {
    assert.throws(() => parseQueries(source));
  }
  assert.throws(() => bindSynthetic('select ?,?'));
});

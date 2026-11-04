"""Validation and PostgreSQL transaction tests for the offline operator tool."""
import copy
import contextlib
import io
import json
import pathlib
import subprocess
import tempfile
import time
import unittest
import uuid
from unittest.mock import patch
import catalog


def fixture():
    return [dict(id=str(uuid.uuid4()), provider='openai-compatible', model='lab-only',
                 usd_per_1k_input='0.00007500', usd_per_1k_output='0.00030000',
                 effective_from='2026-01-01T00:00:00Z')]


class CatalogTest(unittest.TestCase):
    def test_exact_conversion_without_rounding(self):
        self.assertEqual(catalog.validate(fixture())[0][3:5], ('0.000075', '0.000300'))

    def test_invalid_incomplete_or_ambiguous_prices(self):
        for value in ['-1', 'NaN', 'Infinity', '0.0000001', '1000000']:
            rows = fixture()
            rows[0]['usd_per_1k_input'] = value
            with self.assertRaises(ValueError):
                catalog.validate(rows)
        rows = fixture()
        rows[0]['effective_from'] = '2026-01-01'
        with self.assertRaises(ValueError):
            catalog.validate(rows)
        with self.assertRaises(ValueError):
            catalog.validate(fixture() * 2)

    def test_quotes_cannot_escape_the_transaction(self):
        self.assertEqual(catalog.literal("it's evidence"), "'it''s evidence'")

    def test_default_is_offline_and_incomplete_proposal_cannot_apply(self):
        with tempfile.TemporaryDirectory() as directory:
            source = pathlib.Path(directory) / 'approved.json'
            source.write_text(json.dumps(fixture()), encoding='utf-8')
            with patch('sys.argv', ['catalog.py', str(source)]), patch.object(subprocess, 'run') as run:
                with contextlib.redirect_stdout(io.StringIO()) as output:
                    catalog.main()
                self.assertEqual(json.loads(output.getvalue()), {'validated_rows': 1, 'writes': False})
                run.assert_not_called()
            rows = fixture()
            rows[0]['effective_from'] = None
            source.write_text(json.dumps(rows), encoding='utf-8')
            with patch('sys.argv', ['catalog.py', str(source)]), patch.object(subprocess, 'run') as run:
                with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as failure:
                    catalog.main()
                self.assertEqual(failure.exception.code, 2)
                run.assert_not_called()

    def test_sql_proposal_is_offline_and_execution_options_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            source = pathlib.Path(directory) / 'proposal.json'
            source.write_text(json.dumps(fixture()), encoding='utf-8')
            with patch('sys.argv', ['catalog.py', str(source), '--emit-sql', '--proposal-reference', 'review-only']), patch.object(subprocess, 'run') as run:
                with contextlib.redirect_stdout(io.StringIO()) as output:
                    catalog.main()
                self.assertIn('AS proposal_reference', output.getvalue())
                run.assert_not_called()
            for option in ['--apply', '--expected-image', '--approval-reference']:
                with patch('sys.argv', ['catalog.py', str(source), option]), contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as failure:
                        catalog.main()
                    self.assertEqual(failure.exception.code, 2)


class PostgreSqlCatalogTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # Disposable local DB, no ports, no network, no real credentials.
        cls.container = subprocess.check_output(['docker', 'run', '--rm', '-d', '--network', 'none',
            '-e', 'POSTGRES_PASSWORD=synthetic-test-only', 'pgvector/pgvector:pg16'], text=True).strip()
        for _ in range(60):
            if cls.psql('SELECT 1;').returncode == 0:
                break
            time.sleep(0.5)
        else:
            subprocess.run(['docker', 'stop', cls.container], check=True, capture_output=True)
            raise RuntimeError('isolated PostgreSQL unavailable')
        migration = pathlib.Path(__file__).resolve().parents[2] / 'app/src/main/resources/db/migration/V82__ai_call_log_and_model_price.sql'
        schema = migration.read_text(encoding='utf-8').split('CREATE TABLE llm.ai_call_log')[0]
        try:
            cls.psql('CREATE SCHEMA llm;\n' + schema, True)
        except Exception:
            subprocess.run(['docker', 'stop', cls.container], check=True, capture_output=True)
            raise

    @classmethod
    def tearDownClass(cls):
        subprocess.run(['docker', 'stop', cls.container], check=True, capture_output=True)

    @classmethod
    def psql(cls, sql, check=False):
        return subprocess.run(['docker', 'exec', '-i', cls.container, 'psql', '-X', '-At',
                              '-v', 'ON_ERROR_STOP=1', '-U', 'postgres'], input=sql,
                              text=True, capture_output=True, check=check)

    def test_replay_conflict_and_atomicity(self):
        rows = fixture()
        sql = catalog.transaction(catalog.validate(rows), 'isolated-lab')
        self.psql(sql, True)
        self.psql(sql, True)
        self.assertEqual(self.psql('SELECT count(*) FROM llm.ai_model_price;').stdout.strip(), '1')
        changed = copy.deepcopy(rows)
        changed[0]['usd_per_1k_input'] = '0.000076'
        extra = fixture()[0]
        extra['model'] = 'another-lab-only'
        conflict = catalog.transaction(catalog.validate([extra, *changed]), 'isolated-lab')
        self.assertNotEqual(self.psql(conflict).returncode, 0)
        self.assertEqual(self.psql('SELECT count(*) FROM llm.ai_model_price;').stdout.strip(), '1')
        same_time = copy.deepcopy(rows)
        same_time[0]['id'] = str(uuid.uuid4())
        self.assertNotEqual(self.psql(catalog.transaction(catalog.validate(same_time), 'lab')).returncode, 0)
        quoted = fixture()
        quoted[0]['model'] = "lab\\'; DELETE FROM llm.ai_model_price; --"
        self.psql(catalog.transaction(catalog.validate(quoted), "operator's evidence"), True)
        self.assertEqual(self.psql('SELECT count(*) FROM llm.ai_model_price;').stdout.strip(), '2')
        newer = copy.deepcopy(rows)
        newer[0]['id'] = str(uuid.uuid4())
        newer[0]['effective_from'] = '2026-07-01T00:00:00Z'
        self.psql(catalog.transaction(catalog.validate(newer), 'lab'), True)
        self.assertNotEqual(self.psql(sql).returncode, 0)
        self.assertEqual(self.psql('SELECT count(*) FROM llm.ai_model_price;').stdout.strip(), '3')


if __name__ == '__main__':
    unittest.main()

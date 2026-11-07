"""Validation and PostgreSQL transaction tests for the offline operator tool."""
import copy
import contextlib
import io
import json
import pathlib
import subprocess
import sys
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
    # Bounded subprocess calls: a stuck docker exec must fail the setup, not hang the job.
    PROBE_TIMEOUT_SECONDS = 10
    COMMAND_TIMEOUT_SECONDS = 60

    @classmethod
    def setUpClass(cls):
        # Disposable local DB, no ports, no network, no real credentials. No --rm: if PostgreSQL
        # exits during initialization its logs must survive until they are printed; the class
        # cleanup removes the container afterwards.
        cls.container = subprocess.check_output(['docker', 'run', '-d', '--network', 'none',
            '-e', 'POSTGRES_PASSWORD=synthetic-test-only', 'pgvector/pgvector:pg16'], text=True).strip()
        cls.addClassCleanup(cls.remove_container)
        try:
            for _ in range(60):
                try:
                    probe = cls.psql('SELECT 1;', timeout=cls.PROBE_TIMEOUT_SECONDS)
                except subprocess.TimeoutExpired as expired:
                    last_error = f'readiness probe timed out after {expired.timeout}s'
                else:
                    if probe.returncode == 0:
                        break
                    last_error = probe.stderr
                time.sleep(0.5)
            else:
                raise RuntimeError('isolated PostgreSQL unavailable: ' + last_error)
            migration = pathlib.Path(__file__).resolve().parents[2] / 'app/src/main/resources/db/migration/V82__ai_call_log_and_model_price.sql'
            schema = migration.read_text(encoding='utf-8').split('CREATE TABLE llm.ai_call_log')[0]
            cls.psql('CREATE SCHEMA llm;\n' + schema, True)
        except Exception as error:
            if isinstance(error, subprocess.CalledProcessError):
                print(error.stderr, file=sys.stderr)
            cls.print_container_logs()
            raise

    @classmethod
    def print_container_logs(cls):
        try:
            logs = subprocess.run(['docker', 'logs', cls.container], capture_output=True, text=True,
                                  timeout=cls.COMMAND_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            print('docker logs timed out', file=sys.stderr)
        else:
            print(logs.stdout, logs.stderr, file=sys.stderr)

    @classmethod
    def remove_container(cls):
        # Never raise from the cleanup: an error here would hide the original setup failure.
        try:
            removed = subprocess.run(['docker', 'rm', '-f', cls.container], capture_output=True, text=True,
                                     timeout=cls.COMMAND_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            print('docker rm timed out for ' + cls.container, file=sys.stderr)
        else:
            if removed.returncode != 0:
                print(removed.stderr, file=sys.stderr)

    @classmethod
    def psql(cls, sql, check=False, timeout=COMMAND_TIMEOUT_SECONDS):
        # The entrypoint's temporary initialization server only accepts Unix sockets.
        # Loopback TCP becomes available when the final server starts; no port is published.
        return subprocess.run(['docker', 'exec', '-i', '-e', 'PGPASSWORD=synthetic-test-only',
                              '-e', 'PGCONNECT_TIMEOUT=5',
                              cls.container, 'psql', '-h', '127.0.0.1', '-d', 'postgres', '-X', '-At',
                              '-v', 'ON_ERROR_STOP=1', '-U', 'postgres'], input=sql,
                              text=True, capture_output=True, check=check, timeout=timeout)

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


class PostgreSqlSetupFailureTest(unittest.TestCase):
    REMOVE = unittest.mock.call(['docker', 'rm', '-f', 'isolated-test'], capture_output=True, text=True,
                                timeout=PostgreSqlCatalogTest.COMMAND_TIMEOUT_SECONDS)
    LOGS = unittest.mock.call(['docker', 'logs', 'isolated-test'], capture_output=True, text=True,
                              timeout=PostgreSqlCatalogTest.COMMAND_TIMEOUT_SECONDS)

    @staticmethod
    def isolated_fixture():
        # Local subclass: unittest does not discover it and the real class keeps its own state.
        return type('IsolatedPostgreSqlFixture', (PostgreSqlCatalogTest,), {})

    def run_failing_setup(self, fixture, expected, message):
        real_container = vars(PostgreSqlCatalogTest).get('container')
        try:
            with self.assertRaisesRegex(expected, message):
                fixture.setUpClass()
        finally:
            fixture.doClassCleanups()
        self.assertEqual(fixture.tearDown_exceptions, [])
        self.assertEqual(vars(PostgreSqlCatalogTest).get('container'), real_container)

    def test_schema_read_failure_keeps_logs_and_cleans_up_created_container(self):
        fixture = self.isolated_fixture()
        with patch.object(subprocess, 'check_output', return_value='isolated-test') as start, \
                patch.object(fixture, 'psql', return_value=subprocess.CompletedProcess([], 0)), \
                patch.object(pathlib.Path, 'read_text', side_effect=OSError('synthetic read failure')), \
                patch.object(subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run, \
                contextlib.redirect_stderr(io.StringIO()):
            self.run_failing_setup(fixture, OSError, 'synthetic read failure')
        self.assertNotIn('--rm', start.call_args.args[0])
        self.assertEqual(run.call_args_list, [self.LOGS, self.REMOVE])

    def test_readiness_failure_keeps_stderr_and_cleans_up(self):
        fixture = self.isolated_fixture()
        with patch.object(subprocess, 'check_output', return_value='isolated-test'), \
                patch.object(fixture, 'psql',
                             return_value=subprocess.CompletedProcess([], 2, '', 'synthetic connection failure')) as psql, \
                patch.object(time, 'sleep'), \
                patch.object(subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run, \
                contextlib.redirect_stderr(io.StringIO()):
            self.run_failing_setup(fixture, RuntimeError, 'synthetic connection failure')
        self.assertEqual(psql.call_count, 60)
        self.assertEqual(run.call_args_list, [self.LOGS, self.REMOVE])

    def test_hung_readiness_probe_is_bounded_and_cleans_up(self):
        fixture = self.isolated_fixture()
        hung = subprocess.TimeoutExpired(['psql'], PostgreSqlCatalogTest.PROBE_TIMEOUT_SECONDS)
        with patch.object(subprocess, 'check_output', return_value='isolated-test'), \
                patch.object(fixture, 'psql', side_effect=hung) as psql, \
                patch.object(time, 'sleep'), \
                patch.object(subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run, \
                contextlib.redirect_stderr(io.StringIO()):
            self.run_failing_setup(fixture, RuntimeError, 'timed out after 10s')
        self.assertEqual(psql.call_count, 60)
        self.assertEqual(psql.call_args.kwargs, {'timeout': PostgreSqlCatalogTest.PROBE_TIMEOUT_SECONDS})
        self.assertEqual(run.call_args_list, [self.LOGS, self.REMOVE])

    def test_cleanup_failure_does_not_hide_the_setup_error(self):
        fixture = self.isolated_fixture()
        gone = subprocess.CompletedProcess([], 1, '', 'Error: No such container: isolated-test')
        with patch.object(subprocess, 'check_output', return_value='isolated-test'), \
                patch.object(fixture, 'psql', return_value=subprocess.CompletedProcess([], 0)), \
                patch.object(pathlib.Path, 'read_text', side_effect=OSError('synthetic read failure')), \
                patch.object(subprocess, 'run', return_value=gone), \
                contextlib.redirect_stderr(io.StringIO()) as stderr:
            self.run_failing_setup(fixture, OSError, 'synthetic read failure')
        self.assertIn('No such container', stderr.getvalue())


if __name__ == '__main__':
    unittest.main()

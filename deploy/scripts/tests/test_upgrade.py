"""文件级升级回归。只在独立临时目录运行脚本副本，外部服务一律用替身。"""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest


SCRIPTS = Path(__file__).resolve().parents[1]
DEPLOY = SCRIPTS.parent
JAR = 'backend/ruoyi-admin/target/ruoyi-admin.jar'
INDEX = 'frontend/dist/index.html'
SQL = 'backend/script/sql/migration'
INITDB_FLAG = '/var/lib/postgresql/data/smartdock-initdb-complete'
AB = ['a.sql', 'b.sql']
ABC = AB + ['c.sql']

# 记录停服、备份、SQL 和还原边界。外部命令不会委托给宿主机。
FAKES = r'''
fake_command() {
local tool=$1
shift
case "$tool:$*" in
  date:+%Y%m%d-%H%M%S) printf '%s\n' "$STAMP" ;;
  date:*) printf 'test\n' ;;
  flock:*) ;;
  curl:*) printf '{"code":200}\n' ;;
  docker:info|docker:compose\ version) ;;
  docker:inspect*) printf 'healthy\n' ;;
  docker:compose*) printf '%s\n' "$*" >> calls ;;
  docker:exec*'test -f'*) printf '%s\n' "$*" >> calls; [ "$FAIL" != init ] ;;
  docker:*pg_dump*) printf 'dump\n' >> calls; [ "$FAIL" != dump ] && printf 'fake dump\n' ;;
  docker:*pg_restore*' -l') grep -qx 'fake dump' ;;
  docker:*pg_restore*) printf 'restore\n' >> calls; [ "$FAIL" != restore ] ;;
  docker:*--single-transaction*) printf 'migrate\n' >> calls; grep '^-- fixture ' >> executed; [ "$FAIL" != migrate ] ;;
  docker:*sys_oss_config*|docker:*'select count('* ) printf '1\n' ;;
  docker:*psql*|docker:*createdb*|docker:*smartdock-minio*) printf 'db\n' >> calls ;;
  *) printf 'unexpected command: %s\n' "$tool" >&2; exit 92 ;;
esac
}
docker() { fake_command docker "$@"; }
curl() { fake_command curl "$@"; }
flock() { fake_command flock "$@"; }
date() { fake_command date "$@"; }
sleep() { :; }
'''


def put(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(text.encode())


def package(root, tag, names):
    put(root / JAR, 'jar-' + tag)
    put(root / INDEX, 'index-' + tag)
    for name in names:
        put(root / SQL / name, '-- fixture ' + name + '\n')
    put(root / 'migrations.txt', ''.join(n + '\n' for n in names))
    def md5(path):
        return hashlib.md5(path.read_bytes()).hexdigest()
    manifest = dict(tag=tag, commit=tag[-1] * 40, dirty=False, migrations=names,
                    jar=dict(md5=md5(root / JAR)), frontend=dict(indexMd5=md5(root / INDEX)))
    put(root / 'manifest.json', json.dumps(manifest) + '\n')
    put(root / 'MANIFEST.md5', ''.join(f'{md5(f)}  {f.relative_to(root).as_posix()}\n'
                                     for f in root.rglob('*') if f.is_file()))


class UpgradeTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix='upgrade-', dir=os.environ.get('TMPDIR'))
        self.addCleanup(work.cleanup)
        base = Path(work.name).resolve()
        self.root = base / 'installed'
        self.pkg = base / 'package'
        self.deploy = self.root / 'deploy'
        self.state = self.deploy / 'state'
        self.applied = self.state / 'applied-migrations.txt'
        self.installed = self.state / 'installed-manifest.json'
        self.manifest = self.root / 'manifest.json'
        self.bak = self.deploy / 'update/bak/first'
        self.calls = self.deploy / 'calls'
        package(self.root, 'v1', AB)
        package(self.pkg, 'v2', ABC)
        put(self.applied, 'a.sql\nb.sql\n')
        shutil.copyfile(self.manifest, self.installed)
        put(self.calls, '')
        for f in SCRIPTS.iterdir():
            if f.suffix in {'.sh', '.py'}:
                put(self.deploy / 'scripts' / f.name, f.read_text(encoding='utf-8'))
        put(self.deploy / 'mock.sh', FAKES)
        # 即使某个子脚本未加载模拟函数，也绝不落到真实服务命令。
        for name in ('docker', 'curl', 'flock', 'psql', 'pg_dump', 'pg_restore', 'createdb', 'openssl'):
            cmd = self.deploy / 'bin' / name
            put(cmd, '#!/bin/bash\nexit 93\n')
            cmd.chmod(0o755)
        put(self.deploy / '.env', 'SMARTDOCK_PUBLIC_URL=http://example.invalid\n')

    def receipt(self, names, *, dest=None, manifest=None):
        digest = hashlib.sha256((manifest or self.manifest).read_bytes()).hexdigest()
        put((dest or self.state) / 'migration-receipt.json',
            json.dumps(dict(manifestSha256=digest, appliedMigrations=names)))

    def invoke(self, *args, script='upgrade.sh', stamp='first', fail='', success=True):
        # 删除外部目录覆盖和 Bash 启动钩子，固定在副本中解析路径。打包脚本同样统一 LF。
        env = {k: os.environ[k] for k in ('PATH', 'SYSTEMROOT', 'WINDIR', 'COMSPEC') if k in os.environ}
        env.update(STAMP=stamp, FAIL=fail, LC_ALL='C')
        cmd = 'export PATH="$PWD/bin:$PATH" TMPDIR="$PWD" BASH_ENV="$PWD/mock.sh"; exec bash --noprofile --norc "$@"'
        result = subprocess.run([shutil.which('bash'), '--noprofile', '--norc', '-c', cmd, 'test',
                                 'scripts/' + script, '--skip-verify', *args], cwd=self.deploy,
                                env=env, capture_output=True, encoding='utf-8', timeout=120)
        if success:
            self.assertEqual(result.returncode, 0, result.stderr)
        return result

    def cycle(self, title, old=AB, expected=('c.sql',)):
        self.invoke('../../package')
        first = (self.bak / 'new-migrations.txt').read_text().splitlines()
        self.invoke('--rollback', 'first')
        versions = [json.loads(f.read_bytes())['tag'] for f in (self.manifest, self.installed)]
        restored = self.applied.read_text().splitlines()
        self.invoke('../../package', stamp='second')
        second = (self.bak.parent / 'second/new-migrations.txt').read_text().splitlines()
        print(f'{title} | 首次 {first} | 回滚 root/state={"/".join(versions)} 已执行={restored} | 再升 {second}', flush=True)
        self.assertEqual((first, versions, restored, second), (list(expected), ['v1', 'v1'], old, list(expected)))
        self.assertEqual((self.deploy / 'executed').read_text().splitlines(), ['-- fixture ' + x for x in expected] * 2)
        self.assertEqual((self.bak / 'old/applied-migrations.txt').read_text().splitlines(), old)
        self.assertEqual((self.bak / 'old/installed-manifest.json').read_bytes(), (self.bak / 'old/manifest.json').read_bytes())
        self.assertEqual(self.installed.read_bytes(), (self.pkg / 'manifest.json').read_bytes())
        self.assertEqual(self.applied.read_text().splitlines(), ABC)

    def test_existing(self):
        self.receipt(AB)
        self.cycle('已有清单')

    def test_missing_with_receipt(self):
        self.applied.unlink()
        self.receipt(AB)
        self.cycle('清单缺失、有同版执行记录')

    def test_empty(self):
        put(self.applied, '')
        self.receipt([])
        self.cycle('已确认空清单', [], ABC)

    def test_directory_is_not_history(self):
        self.applied.unlink()
        self.receipt(['a.sql'])
        self.cycle('目录有 a、b，仅执行 a', ['a.sql'], ['b.sql', 'c.sql'])

    def test_list_alone_is_not_credential(self):
        # setUp 的清单与包内文件一致，正是旧 install.sh 从迁移目录生成的形态；
        # 没有同版执行记录时不能推断这些脚本都执行过。
        self.assert_blocked('../../package', show=True, label='旧脚本仅按目录清单、无执行记录')

    def assert_blocked(self, *args, show=False, label='清单缺失、无执行记录'):
        put(self.calls, '')
        def snapshot():
            return {p: p.read_bytes() if p.is_file() else None for p in self.root.rglob('*')}
        before = snapshot()
        result = self.invoke(*args, success=False, stamp='rejected')
        calls = self.calls.read_text().splitlines()
        unchanged = before == snapshot()
        if show:
            print(f'{label} | 退出码={result.returncode} | 外部写操作={len(calls)} | 文件未变={unchanged}', flush=True)
        self.assertNotEqual(result.returncode, 0, '缺少有效证据时仍然执行成功')
        self.assertRegex(result.stderr, '清单|执行记录|快照|版本|迁移|回滚')
        self.assertEqual(calls, [])
        self.assertTrue(unchanged)

    def test_no_receipt(self):
        self.applied.unlink()
        self.assert_blocked('../../package', show=True)

    def test_wrong_version_or_inconsistent_record(self):
        self.applied.unlink()
        self.receipt(AB, manifest=self.pkg / 'manifest.json')
        self.assert_blocked('../../package')
        self.receipt(AB)
        put(self.applied, '')
        self.assert_blocked('../../package')
        self.applied.unlink()
        shutil.copyfile(self.pkg / 'manifest.json', self.installed)
        self.assert_blocked('../../package')
        shutil.copyfile(self.manifest, self.installed)
        put(self.root / JAR, 'different build')
        self.assert_blocked('../../package')

    def test_damaged_or_unconfirmed(self):
        self.receipt(AB)
        put(self.applied, 'c.sql\n')  # 另一版的清单会让 c 被跳过
        self.assert_blocked('../../package')
        put(self.applied, '')  # 旧脚本回滚缺历史时也可能写出零字节文件
        self.assert_blocked('../../package')
        self.applied.unlink()
        self.receipt(None)
        self.assert_blocked('../../package')
        self.receipt(['../a.sql'])
        self.assert_blocked('../../package')
        self.receipt(AB)
        self.installed.unlink()
        self.assert_blocked('../../package')

    def test_legacy_backup(self):
        self.receipt(AB)
        self.invoke('../../package')
        old = self.bak / 'old'
        for name in ('installed-manifest.json', 'migration-receipt.json'):
            (old / name).unlink(missing_ok=True)
        put(self.bak / 'meta.env', 'OLD_TAG=v1\nOLD_COMMIT=' + '1' * 40 + '\n')
        # 旧格式快照没有独立执行记录：清单不能被当作已执行凭据。
        self.assert_blocked('--rollback', 'first', show=True, label='旧格式快照无执行记录')
        (old / 'applied-migrations.txt').unlink()
        self.assert_blocked('--rollback', 'first')
        self.receipt(AB, dest=old, manifest=old / 'manifest.json')
        self.invoke('--rollback', 'first')
        self.assertEqual(self.manifest.read_bytes(), (old / 'manifest.json').read_bytes())
        self.assertEqual(self.installed.read_bytes(), (old / 'manifest.json').read_bytes())
        self.assertEqual(self.applied.read_text().splitlines(), AB)

    def test_incomplete_backup(self):
        self.receipt(AB)
        self.invoke('../../package')
        for name in ('old/manifest.json', 'old/migrations.txt', 'old/installed-manifest.json',
                     'old/applied-migrations.txt', 'old/migration-receipt.json', 'old/backend-script-sql.tar.gz', 'db.dump'):
            file = self.bak / name
            self.assertTrue(file.is_file(), f'快照缺少 {name}')
            content = file.read_bytes()
            file.unlink()
            try:
                self.assert_blocked('--rollback', 'first')
            finally:
                file.write_bytes(content)
        self.installed.unlink()
        self.installed.mkdir()  # 目标路径不可替换，必须在还原前拒绝
        self.assert_blocked('--rollback', 'first')

    def fresh_install_setup(self):
        # 模拟空数据目录首装。SQL 目录里额外的 c 不在本次 initdb 中。
        shutil.rmtree(self.state)
        put(self.root / SQL / 'c.sql', '-- fixture c.sql\n')
        put(self.deploy / 'sql/initdb/08_migrations.sql', ''.join(
            f'-- ===================== {n} =====================\n-- fixture {n}\n' for n in AB))
        names = ('POSTGRES_PASSWORD', 'REDIS_PASSWORD', 'MINIO_USER', 'MINIO_PASSWORD',
                 'SMARTDOCK_AI_CONFIG_KEY', 'SMARTDOCK_MCP_HEADERS_KEY',
                 'SMARTDOCK_JWT_SECRET', 'SMARTDOCK_CONVERTER_TOKEN')
        put(self.deploy / '.env', 'SMARTDOCK_PUBLIC_URL=http://example.invalid\n' +
            ''.join(f'{k}={str(i) * 32}\n' for i, k in enumerate(names)))
        return ['--skip-sandbox', '--skip-schedule']

    def test_install_records_once(self):
        args = self.fresh_install_setup()
        self.invoke(*args, script='install.sh')
        self.assertIn('test -f ' + INITDB_FLAG, self.calls.read_text())
        self.assertEqual(self.applied.read_text().splitlines(), AB)
        self.assertEqual(self.installed.read_bytes(), self.manifest.read_bytes())
        receipt = json.loads((self.state / 'migration-receipt.json').read_bytes())
        self.assertEqual(receipt['appliedMigrations'], AB)
        self.assertEqual(receipt['manifestSha256'], hashlib.sha256(self.manifest.read_bytes()).hexdigest())
        put(self.deploy / 'data/postgres/PG_VERSION', '17')
        self.applied.unlink()
        (self.state / 'migration-receipt.json').unlink()
        put(self.calls, '')
        result = self.invoke(*args, script='install.sh', success=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.calls.read_text(), '')
        self.assertFalse(self.applied.exists())
        self.assertFalse((self.state / 'migration-receipt.json').exists())

    def test_install_needs_08_completion_flag(self):
        args = self.fresh_install_setup()
        before = {p: p.read_bytes() for p in
                  (self.manifest, self.root / 'migrations.txt', self.root / 'MANIFEST.md5')}
        result = self.invoke(*args, script='install.sh', fail='init', success=False)
        calls = self.calls.read_text()
        published = (self.applied.exists() or self.installed.exists() or
                     (self.state / 'migration-receipt.json').exists())
        backend = 'up -d --build backend frontend' in calls
        print(f'08 失败后容器重启仍健康、无完成标志 | 退出码={result.returncode} | '
              f'已发布凭据={published} | 已起后端={backend}', flush=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertRegex(result.stderr, 'PostgreSQL 初始化超时')
        self.assertIn('test -f ' + INITDB_FLAG, calls)
        self.assertFalse(published)
        self.assertNotIn('up -d --build backend frontend', calls)
        self.assertNotIn('smartdock-minio', calls)
        for path, content in before.items():
            self.assertEqual(path.read_bytes(), content)

    def test_initdb_completion_marker_script_and_mount(self):
        script = DEPLOY / 'sql/initdb/09_initdb_complete.sh'
        self.assertTrue(script.is_file(), '缺少 PostgreSQL 初始化完成标志脚本')
        raw = script.read_bytes()
        self.assertNotIn(b'\r', raw, '完成标志脚本必须使用 LF 行尾')
        text = raw.decode('utf-8')
        self.assertIn('PGDATA', text)
        self.assertIn('smartdock-initdb-complete', text)
        self.assertNotIn('psql', text)
        compose = (DEPLOY / 'docker-compose.yml').read_text(encoding='utf-8').replace('\r\n', '\n')
        self.assertIn('- ./sql/initdb/09_initdb_complete.sh:'
                      '/docker-entrypoint-initdb.d/09_initdb_complete.sh:ro', compose)
        self.assertLess(compose.index('08_migrations.sql:'), compose.index('09_initdb_complete.sh:'))

        work = Path(tempfile.mkdtemp(prefix='pgdata-', dir=os.environ.get('TMPDIR')))
        self.addCleanup(shutil.rmtree, work, True)
        pgdata = work / 'pgdata'
        pgdata.mkdir()
        env = {k: os.environ[k] for k in ('PATH', 'SYSTEMROOT', 'WINDIR', 'COMSPEC') if k in os.environ}
        env['PGDATA'] = 'pgdata'
        cmd = [shutil.which('bash'), '--noprofile', '--norc', str(script)]
        result = subprocess.run(cmd, cwd=work, env=env, capture_output=True, encoding='utf-8', timeout=60)
        self.assertEqual(result.returncode, 0, result.stderr)
        files = [p.relative_to(work).as_posix() for p in work.rglob('*') if p.is_file()]
        self.assertEqual(files, ['pgdata/smartdock-initdb-complete'])
        env.pop('PGDATA')
        result = subprocess.run(cmd, cwd=work, env=env, capture_output=True, encoding='utf-8', timeout=60)
        self.assertNotEqual(result.returncode, 0)

    def test_failures(self):
        self.receipt(AB)
        for failure in ('dump', 'migrate'):
            result = self.invoke('../../package', stamp=failure, fail=failure, success=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(failure, self.calls.read_text().splitlines())
            self.assertEqual(self.applied.read_text().splitlines(), AB)
            self.assertEqual(self.installed.read_bytes(), self.manifest.read_bytes())
            self.assertEqual((self.root / JAR).read_text(), 'jar-v1')
        self.invoke('../../package')
        result = self.invoke('--rollback', 'first', fail='restore', success=False)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('restore', self.calls.read_text().splitlines())
        self.assertEqual(self.applied.read_text().splitlines(), ABC)
        self.assertEqual(self.installed.read_bytes(), self.manifest.read_bytes())
        self.assertEqual((self.root / JAR).read_text(), 'jar-v2')
        self.assert_blocked('../../package')
        self.invoke('--rollback', 'first')
        self.assertEqual(self.applied.read_text().splitlines(), AB)


if __name__ == '__main__':
    print('升级 → 回滚 → 再升级（隔离文件，服务命令均模拟）', flush=True)
    print('root/state 分别读取 manifest.json 与 state/installed-manifest.json', flush=True)
    run = unittest.main(verbosity=2, exit=False).result
    print(f'测试 {run.testsRun} 项，失败 {len(run.failures)}，异常 {len(run.errors)}，跳过 {len(run.skipped)}')
    raise SystemExit(0 if run.wasSuccessful() else 1)

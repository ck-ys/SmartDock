"""从 deploy/ 调用。在内存中核实版本和执行证据，通过后才把整组文件写到暂存目录。"""
import hashlib
import json
from pathlib import Path
import re
import shutil
import sys
import tarfile
import tempfile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def names(items):
    require(isinstance(items, list) and all(isinstance(n, str) and re.fullmatch(
        r'[A-Za-z0-9][A-Za-z0-9_.-]*\.sql', n) for n in items), '迁移文件名清单格式错误')
    require(len(set(items)) == len(items), '迁移清单有重复项')
    return sorted(items)


def read_list(path):
    text = path.read_text(encoding='utf-8')
    # 两种打包脚本分别用零字节和单个换行表示空列表。
    return names([] if text in ('', '\n') else text.splitlines())


def md5(stream):
    digest = hashlib.md5()
    for block in iter(lambda: stream.read(1024 * 1024), b''):
        digest.update(block)
    return digest.hexdigest()


def check_release(root, manifest, rollback):
    require(all(isinstance(manifest[k], str) and manifest[k].strip() for k in ('tag', 'commit')),
            '版本标识缺失')
    jar = root / ('ruoyi-admin.jar' if rollback else 'backend/ruoyi-admin/target/ruoyi-admin.jar')
    with jar.open('rb') as stream:
        require(md5(stream) == manifest['jar']['md5'], 'jar 与版本记录不符')
    if rollback:
        with tarfile.open(root / 'frontend-dist.tar.gz', 'r:gz') as archive:
            index = md5(archive.extractfile('dist/index.html'))
    else:
        with (root / 'frontend/dist/index.html').open('rb') as stream:
            index = md5(stream)
    require(index == manifest['frontend']['indexMd5'], '前端入口与版本记录不符')
    declared = names(manifest['migrations'])
    require(read_list(root / 'migrations.txt') == declared, '包清单与版本记录不符')
    require((root / 'MANIFEST.md5').stat().st_size, '缺少包校验记录')
    return declared


def history(root, raw, rollback):
    state = root if rollback else Path('state')
    applied = state / 'applied-migrations.txt'
    receipt = state / 'migration-receipt.json'
    installed = state / 'installed-manifest.json'
    legacy = False
    if rollback:
        meta = dict(line.split('=', 1) for line in (root.parent / 'meta.env').read_text(encoding='utf-8').splitlines() if line)
        version = json.loads(raw)
        require(meta['OLD_TAG'] == version['tag'] and meta['OLD_COMMIT'] == version['commit'],
                '快照与旧版本不符')
        legacy = 'STATE_FORMAT' not in meta
        if not legacy:
            require(meta['STATE_FORMAT'] == '2' and applied.is_file() and receipt.is_file(), '快照状态不完整')
    # 旧升级快照只保存根 manifest，已与快照的 meta.env 及实际产物交叉核对。
    if not legacy or installed.exists():
        require(installed.read_bytes() == raw, '两份版本记录不一致')
    # 旧 install.sh 只按迁移目录生成清单，清单等于包内文件也不能证明执行过。
    # 只有绑定此版本 manifest 字节的独立执行记录才能重建或确认已执行范围。
    if rollback and not receipt.is_file():
        raise ValueError('快照缺少同版执行记录（migration-receipt.json），请先核实备份当时的实际执行范围并补齐凭据')
    require(receipt.is_file(), '缺少同版执行记录（migration-receipt.json），清单或目录不能证明已执行，请核实后补齐凭据')
    record = json.loads(receipt.read_bytes())
    require(record['manifestSha256'] == hashlib.sha256(raw).hexdigest(), '执行记录不属于此版本')
    confirmed = names(record['appliedMigrations'])
    actual = read_list(applied) if applied.exists() else None
    require(actual is None or actual == confirmed, '执行记录与清单不符')
    return confirmed


def prepare(mode, root, work=None):
    raw = (root / 'manifest.json').read_bytes()
    manifest = json.loads(raw)
    declared = check_release(root, manifest, mode == 'rollback')
    if mode == 'package':
        previous = read_list(work / 'backup/old/applied-migrations.txt')
        for name in sorted(set(declared) - set(previous)):
            require((root / 'backend/script/sql/migration' / name).is_file(), f'缺少迁移文件 {name}')
            print(name)
        applied = sorted(set(previous) | set(declared))
    elif mode == 'install':
        init = Path('sql/initdb/08_migrations.sql').read_text(encoding='utf-8')
        applied = names(re.findall(r'^-- ===================== (\S+\.sql) =====================$', init, re.M))
        require(applied == declared, '首装 SQL 与交付包清单不符')
    else:
        require(mode in ('current', 'rollback'), '未知操作')
        applied = history(root, raw, mode == 'rollback')

    # 新版记录暂存于工作目录，只有数据库操作成功后调用方才会发布到 state/。
    stage = work or Path(tempfile.mkdtemp(prefix='.migration-', dir='.'))
    dest = stage / ('backup/old' if mode == 'current' else 'next')
    try:
        dest.mkdir(parents=True)
        for name in ('migrations.txt', 'MANIFEST.md5'):
            shutil.copyfile(root / name, dest / name)
        for name in ('manifest.json', 'installed-manifest.json'):
            (dest / name).write_bytes(raw)
        (dest / 'applied-migrations.txt').write_bytes(''.join(n + '\n' for n in applied).encode())
        record = dict(manifestSha256=hashlib.sha256(raw).hexdigest(), appliedMigrations=applied)
        (dest / 'migration-receipt.json').write_bytes((json.dumps(record) + '\n').encode())
    except OSError:
        if work is None:
            shutil.rmtree(stage)
        raise
    if work is None:
        print(stage.name)


if __name__ == '__main__':
    # Bash 的 read 会把 CR 当文件名的一部分，Git Bash 下也统一输出 LF。
    sys.stdout.reconfigure(newline='\n')
    try:
        prepare(sys.argv[1], *map(Path, sys.argv[2:]))
    except (OSError, ValueError, TypeError, KeyError, tarfile.TarError, EOFError) as error:
        sys.exit(f'版本与迁移记录校验失败：{error}')

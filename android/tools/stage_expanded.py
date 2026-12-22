"""Stage private study deltas from a consistent read-only campaign snapshot.

The output contains expanded/index.tsv and only new content-addressed objects.
Keep the existing objects and install the index last. This command never uploads.
"""
import argparse
from contextlib import closing
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import zipfile

TOOLS = Path(__file__).resolve().parent
LIMIT = 8 << 20
JAVA = 'org.gtopen.coach.core.PublishExpanded'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def verified(folder, size, digest):
    require(re.fullmatch('[0-9a-f]{64}', digest) and 0 < int(size) <= LIMIT, 'Bad object reference')
    path = folder / (digest + '.gtx')
    require(path.stat().st_size == int(size), 'Wrong size for ' + path.name)
    data = path.read_bytes()
    require(hashlib.sha256(data).hexdigest() == digest, 'Checksum mismatch for ' + path.name)
    return data


def unpack(data):
    with gzip.GzipFile(fileobj=io.BytesIO(data)) as stream:
        text = stream.read(LIMIT + 1)
    require(0 < len(text) <= LIMIT, 'Invalid manifest size')
    return text.decode('utf-8')


def catalogue(folder):
    """Trust existing published pages, but verify every manifest used for merging."""
    index = folder / 'index.tsv'
    require(0 < index.stat().st_size <= 1 << 20, 'Invalid catalogue size')
    rows, pages = {}, {}
    for row in index.read_text(encoding='utf-8').splitlines():
        title, count, size, digest = row.split('\t')
        require(title and title not in rows and len(rows) < 4096, 'Duplicate or oversized catalogue')
        rows[title] = row
        entries, ids = {}, set()
        for line in unpack(verified(folder, size, digest)).splitlines():
            fields = line.split('\t')
            require(len(fields) == 9 and fields[1] == title, 'Wrong manifest title or format')
            ident, street, n = map(int, (fields[0], fields[2], fields[5]))
            key = street, fields[3]
            require(0 < ident <= 2147483647 and ident not in ids and key not in entries, 'Duplicate page')
            require(street in (3, 4, 5) and n > 0 and 0 <= float(fields[6]) <= 1, 'Invalid coverage')
            require(0 < int(fields[7]) <= LIMIT and re.fullmatch('[0-9a-f]{64}', fields[8]), 'Bad page reference')
            ids.add(ident)
            entries[key] = fields
        require(0 < len(entries) == int(count) <= 150000, 'Wrong manifest count')
        pages[title] = entries
    return rows, pages


def coverage(pages):
    return sum(int(row[5]) for row in pages.values())


def snapshot_path(folder, tmp):
    """A live WAL is read under SQLite's normal read locks, including committed WAL frames.

    Opening a *closed* WAL database even with mode=ro can create -shm and -wal.
    In that case open a private copy and reject a writer starting during the copy.
    """
    db = folder / 'expanded.sqlite'
    wal, shm, journal = (folder / ('expanded.sqlite-' + s) for s in ('wal', 'shm', 'journal'))
    if wal.exists() and shm.exists():
        return db

    def stamp():
        require(not any(p.exists() for p in (wal, shm, journal)), 'SQLite files changing, retry on next check')
        info = db.stat()
        return info.st_ino, info.st_size, info.st_mtime_ns

    before = stamp()
    private = tmp / 'closed.sqlite'
    shutil.copyfile(db, private)
    require(stamp() == before, 'SQLite file changing, retry on next check')
    return private


def snapshot(db, plans, prior, scratch):
    """Release the WAL read transaction before any rendering or Java work."""
    scratch.execute('CREATE TABLE pages(model,street,texture,example,n,maxgap,classes,weights,'
                    'PRIMARY KEY(model,street,texture))')
    selected = {}
    with closing(sqlite3.connect(db.as_uri() + '?mode=ro', uri=True, isolation_level=None)) as source:
        source.execute('PRAGMA query_only=ON')
        source.execute('BEGIN')
        saved = source.execute('SELECT COUNT(*) FROM results WHERE gap BETWEEN 0 AND 1').fetchone()[0]
        totals = dict(source.execute('SELECT model,SUM(n) FROM pages GROUP BY model'))
        require(sum(totals.values()) == saved, 'Inconsistent accepted result and page counts')
        for model, total in totals.items():
            require(0 <= model < len(plans), 'Unknown model in campaign database')
            title = plans[model]['title']
            old = prior.get(title, {})
            if total <= coverage(old):
                continue
            next_id = max((int(row[0]) for row in old.values()), default=0) + 1
            keys = {}
            # Fetch the compressed weight BLOB only for pages that actually advanced.
            for rowid, street, texture, n in source.execute(
                    'SELECT rowid,street,texture,n FROM pages WHERE model=? ORDER BY street,texture', (model,)):
                key = street, texture
                before = old.get(key)
                if before and n <= int(before[5]):
                    continue
                ident = int(before[0]) if before else next_id
                if not before:
                    next_id += 1
                keys[key] = ident, n
                row = source.execute('SELECT * FROM pages WHERE rowid=?', (rowid,)).fetchone()
                scratch.execute('INSERT INTO pages VALUES(?,?,?,?,?,?,?,?)', row)
            if keys:
                selected[model] = keys
        source.rollback()
    scratch.commit()
    return saved, selected


def stable_ids(original, dest, keys):
    # Campaign export numbers a subset from 1. The phone verifies a full index row
    # inside each object, so retain IDs even when a new texture sorts before older ones.
    if all(i == ident for i, (ident, _) in enumerate(keys.values(), 1)):
        original.replace(dest)
        return
    index = []
    with zipfile.ZipFile(original) as src, zipfile.ZipFile(dest, 'w', zipfile.ZIP_DEFLATED, compresslevel=1) as out:
        for row in src.read('index.tsv').decode('utf-8').splitlines():
            f = row.split('\t')
            data = src.read(f[0] + '.tsv')
            f[0] = str(keys[int(f[2]), f[3]][0])
            out.writestr(f[0] + '.tsv', data)
            index.append('\t'.join(f))
        out.writestr('index.tsv', '\n'.join(index) + '\n')


def render(folder, classes, tmp, scratch, plans, selected):
    # Reuse the campaign's exact CPU table export and stored layouts. Never
    # initialise its device engine, create new trees or open its writable database.
    sys.dont_write_bytecode = True
    sys.path.insert(0, str(TOOLS.parents[1] / 'output' / 'opencl-python'))
    campaign = runpy.run_path(str(TOOLS / 'expand-campaign.py'))
    trees = json.loads((folder / 'trees.json').read_bytes())
    require(len(trees) == len(plans), 'Plans and GTOpen trees do not match')
    archives = tmp / 'archives'
    archives.mkdir()
    for model, keys in selected.items():
        menus = {model: campaign['Menu'](plans[model], trees[model])}
        original = tmp / 'delta.zip'
        count = campaign['export'](scratch, menus, original, only=model)
        require(count == len(keys), 'Incomplete campaign export')
        stable_ids(original, archives / f'study-{model+1:03}.zip', keys)
    target = tmp / 'generated'
    subprocess.run(['java', '-Xmx512m', '-XX:ActiveProcessorCount=2', '-cp', str(classes), JAVA,
                    str(target), str(archives)], check=True, stdout=subprocess.DEVNULL,
                   creationflags=subprocess.BELOW_NORMAL_PRIORITY_CLASS if os.name == 'nt' else 0)
    return target


def put(current, staged, data):
    require(0 < len(data) <= LIMIT, 'Bad compressed object size')
    digest = hashlib.sha256(data).hexdigest()
    name = digest + '.gtx'
    if (current / name).is_file():
        verified(current, len(data), digest)
    else:
        (staged / name).write_bytes(data)
    return str(len(data)), digest


def merge(current, staged, generated, rows, prior, expected):
    _, changed = catalogue(generated)
    require(changed.keys() == expected.keys(), 'Wrong set of exported models')
    for title, delta in changed.items():
        require(delta.keys() == expected[title].keys(), 'Wrong set of exported pages')
        merged = prior.setdefault(title, {})
        for key, fields in delta.items():
            require((int(fields[0]), int(fields[5])) == expected[title][key], 'Wrong page ID or coverage')
            require(key not in merged or int(fields[5]) > int(merged[key][5]), 'Coverage regression')
            data = verified(generated, fields[7], fields[8])
            put(current, staged, data)
            merged[key] = fields
        require(len(merged) <= 150000, 'Too many pages in a study')
        text = ''.join('\t'.join(fields) + '\n' for fields in merged.values())
        size, digest = put(current, staged, gzip.compress(text.encode('utf-8'), compresslevel=6, mtime=0))
        folder = staged if (staged / (digest+'.gtx')).is_file() else current
        require(unpack(verified(folder, size, digest)) == text, 'Manifest round trip failed')
        rows[title] = '\t'.join((title, str(len(merged)), size, digest))


def stage(folder, output, current, classes):
    folder, output, current = folder.resolve(), output.resolve(), current.resolve()
    require(not output.is_relative_to(folder) and not output.is_relative_to(current),
            'Staging must be outside the campaign and the private deployment')
    dest = output / 'expanded'
    require(not dest.exists() or (not dest.is_symlink() and not any(dest.iterdir())), 'Use a fresh staging directory')
    current = current / 'expanded'
    rows, prior = catalogue(current)
    plans = json.loads((folder / 'plans.json').read_bytes())
    require(len(set(p['title'] for p in plans)) == len(plans), 'Ambiguous campaign titles')
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output, prefix='.staging-') as work:
        tmp = Path(work)
        staged = tmp / 'expanded'
        staged.mkdir()
        with closing(sqlite3.connect(tmp / 'snapshot.sqlite')) as scratch:
            saved, selected = snapshot(snapshot_path(folder,tmp), plans, prior, scratch)
            if selected:
                generated = render(folder, classes, tmp, scratch, plans, selected)
                expected = {plans[k]['title']: keys for k, keys in selected.items()}
                merge(current, staged, generated, rows, prior, expected)
        data = ('\n'.join(rows.values()) + '\n').encode('utf-8') if selected else (current/'index.tsv').read_bytes()
        require(len(rows) <= 4096 and 0 < len(data) <= 1 << 20, 'Catalogue too large')
        files = list(staged.glob('*.gtx'))
        result = dict(saved=saved, pages=sum(map(len, prior.values())), scenarios=len(rows),
                      changed=sum(map(len, selected.values())), changed_scenarios=len(selected),
                      boards=sum(map(coverage, prior.values())), objects=len(files),
                      bytes=len(data)+sum(f.stat().st_size for f in files))
        dest.mkdir(exist_ok=True)
        for f in files:
            f.replace(dest / f.name)
        (staged / 'index.tsv').write_bytes(data)
        (staged / 'index.tsv').replace(dest / 'index.tsv')
    return result


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('folder', 'output', 'current', 'classes'):
        parser.add_argument('--' + flag, required=True, type=Path)
    print(json.dumps(stage(**vars(parser.parse_args())), sort_keys=True))

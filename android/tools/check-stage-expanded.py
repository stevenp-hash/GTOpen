"""Exercise the incremental exporter using disposable copies of the small example run."""
import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
from stage_expanded import JAVA, TOOLS, catalogue, unpack, verified

ROOT = TOOLS.parents[1]


def checks(classes, sample, base):
    folder, current = base / 'example', base / 'current'
    folder.mkdir()
    for name in ['expanded.sqlite','plans.json','trees.json']:
        shutil.copyfile(sample / name, folder / name)
    subprocess.run(['java','-Xmx256m','-cp',str(classes),JAVA,str(current/'expanded'),
                    str(TOOLS.parent/'study/expanded.zip')],check=True)

    def stage(target, previous=current):
        result = subprocess.run([sys.executable,str(TOOLS/'stage_expanded.py'),'--folder',str(folder),
                                 '--current',str(previous),'--classes',str(classes),'--output',str(target)],
                                text=True,stdout=subprocess.PIPE,check=True)
        print(target.name, result.stdout.strip())
        return json.loads(result.stdout)

    def hashes(path):
        # SQLite protects its transient shared-memory lock region on Windows.
        return {p.name:hashlib.sha256(p.read_bytes()).digest() for p in path.iterdir()
                if p.is_file() and not p.name.endswith('-shm')}

    original, before = hashes(current/'expanded'), hashes(folder)
    start = stage(base/'unchanged')
    assert start['saved']==start['pages']==72 and start['changed']==start['objects']==0
    assert before==hashes(folder) and original==hashes(current/'expanded')
    assert not (folder/'expanded.sqlite-shm').exists()
    assert (base/'unchanged/expanded/index.tsv').read_bytes()==(current/'expanded/index.tsv').read_bytes()

    # Add a scenario in the fixture. The real campaign and the published tree are never opened.
    for filename in ['plans.json','trees.json']:
        file=folder/filename
        values=json.loads(file.read_bytes())
        values.append(dict(values[0]))
        if filename=='plans.json':
            values[-1]['title']='New scenario for export checks'
        file.write_text(json.dumps(values), encoding='utf-8')

    delta=base/'delta'
    with closing(sqlite3.connect(folder/'expanded.sqlite')) as writer:
        writer.execute('PRAGMA journal_mode=WAL')
        writer.execute('PRAGMA wal_autocheckpoint=0')
        # Simulate more coverage of one texture, one new texture and one missing prior texture.
        writer.execute("DELETE FROM pages WHERE model=0 AND example='Ks8h2dQc9h'")
        writer.execute("DELETE FROM results WHERE model=0 AND board='Ks8h2dQc9h'")
        writer.execute("UPDATE pages SET n=n+2 WHERE model=0 AND example='As7h2d'")
        for board in ('Ac7d2s','Ah7s2d','9h8h7s'):
            writer.execute("INSERT INTO results SELECT model,?,gap,iterations FROM results WHERE model=0 AND board='As7h2d'",(board,))
        writer.execute("INSERT INTO pages SELECT 0,street,'Middle · Two-tone · Connected','9h8h7s',1,maxgap,classes,weights "
                       "FROM pages WHERE model=0 AND example='As7h2d'")
        writer.execute("INSERT INTO results SELECT 12,board,gap,iterations FROM results WHERE model=0 AND board='Ks8h2d'")
        writer.execute("INSERT INTO pages SELECT 12,street,texture,example,n,maxgap,classes,weights FROM pages WHERE model=0 AND example='Ks8h2d'")
        writer.commit()
        writer.execute('BEGIN IMMEDIATE')
        writer.execute('DELETE FROM results')  # The reader must see only committed WAL frames.
        frozen=hashes(folder)
        change=stage(delta)
        after=hashes(folder)
        for name in ('expanded.sqlite','expanded.sqlite-wal','plans.json','trees.json'):
            assert frozen[name]==after[name]
        assert not writer.execute('SELECT COUNT(*) FROM results').fetchone()[0]
        writer.rollback()
    assert change['saved']==75 and change['boards']==76 and change['pages']==74
    assert change['scenarios']==13 and change['changed']==3 and change['objects']==5
    assert original==hashes(current/'expanded')

    merged=base/'merged'
    shutil.copytree(current,merged)
    shutil.copytree(delta,merged,dirs_exist_ok=True)
    old_rows,old=catalogue(current/'expanded')
    new_rows,new=catalogue(merged/'expanded')
    assert sum(new_rows[t]==row for t,row in old_rows.items())==11
    for title, pages in old.items():
        for key, fields in pages.items():
            updated=new[title][key]
            assert updated[0]==fields[0] and int(updated[5])>=int(fields[5])
            if updated[5]==fields[5]:
                assert updated==fields
    for pages in new.values():
        for row in pages.values():
            page=unpack(verified(merged/'expanded',row[7],row[8]))
            assert page.startswith('\t'.join(row[:7])+'\n')
    # Check the overlay with Android's actual lazy reader and a local-only transport.
    checker=base/'checks'
    subprocess.run(['javac','--release','17','-encoding','UTF-8','-cp',str(classes),'-d',str(checker),
                    str(TOOLS.parent/'checks/OnlineExpandedChecks.java')],check=True)
    subprocess.run(['java','-Xmx192m','-cp',os.pathsep.join(map(str,(checker,classes))),
                    'org.gtopen.coach.core.OnlineExpandedChecks',str(merged)],check=True)
    assert stage(base/'repeat',merged)['changed']==0
    for name in ['expanded.sqlite','plans.json','trees.json']:
        shutil.copyfile(sample/name,folder/name)
    older=stage(base/'older',merged)
    assert older['changed']==0 and older['boards']==76 and older['scenarios']==13
    print('Read-only snapshot, selective export, manifest integrity and coverage retention passed')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--classes',type=Path,default=ROOT/'output/private-tools')
    parser.add_argument('--sample',type=Path,default=ROOT/'output/study-test/example-trees')
    args=parser.parse_args()
    with tempfile.TemporaryDirectory(dir=ROOT/'output',prefix='expanded-snapshot-check-') as work:
        checks(args.classes,args.sample,Path(work))

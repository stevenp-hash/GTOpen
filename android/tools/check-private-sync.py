"""Offline synthetic tests for fail-closed publication and checkpoint gates."""
from pathlib import Path
import gzip
import hashlib
import runpy
import struct
import tempfile
from private_repository import git, Repository, validate_metadata

sync=runpy.run_path(str(Path(__file__).with_name('sync-studies.py')))
valid={'visibility':'private','private':True,'id':17,'full_name':'owner/studies',
       'default_branch':'main','permissions':{'push':True}}
validate_metadata(valid,'owner/studies',17)
for k,v in [('id',18),('private',False),('visibility','public'),('fork',True),('archived',True),
            ('full_name','other/studies'),('permissions',{}),('default_branch','other')]:
    try: validate_metadata(dict(valid,**{k:v}),'owner/studies',17)
    except ValueError: pass
    else: raise AssertionError(k)

with tempfile.TemporaryDirectory() as temp:
    root=Path(temp)
    origin=root/'origin.git'
    folder=root/'checkout'
    git(root,'init','--bare','-b','main',str(origin))
    git(root,'init','-b','main',str(folder))
    (folder/'old.txt').write_text('retained')
    git(folder,'add','old.txt')
    git(folder,'-c','user.name=test','-c','user.email=test@example.invalid','commit','-m','base')
    git(folder,'remote','add','origin',str(origin))
    import subprocess
    subprocess.run(['git','push','origin','main'],cwd=folder,check=True)
    class Local(Repository):
        calls=0
        def verify(self):
            self.calls+=1
            if self.calls==1: raise ValueError('Simulate visibility change before push')
    r=Local(folder,'owner/studies',17)
    r.url=str(origin)
    head=r.base()
    stage=root/'stage'
    (stage/'sync').mkdir(parents=True)
    (stage/'sync/progress.json').write_text('{"heads": {}}\n')
    (stage/'three').mkdir()
    data=b'12345'
    digest=hashlib.sha256(data).hexdigest()
    (stage/'three'/(digest+'.gz')).write_bytes(data)
    (stage/'three/index.tsv').write_bytes(b'new\n')
    try: r.publish(stage,head)
    except ValueError as exc: assert 'visibility' in str(exc)
    else: raise AssertionError('Public repository accepted')
    assert r.base()==head and git(origin,'rev-parse','HEAD').decode().strip()==head
    now=r.publish(stage,head)
    assert now!=head and r.base()==now and (folder/'old.txt').read_text()=='retained'
    assert (folder/'three/index.tsv').read_bytes()==b'new\n'
    for bad in ['personal.txt','three/'+'0'*64+'.gz','other/index.tsv']:
        p=stage/bad
        p.parent.mkdir(exist_ok=True)
        p.write_text('rejected')
        try: r.publish(stage,now)
        except ValueError: pass
        else: raise AssertionError('Unexpected output accepted')
        p.unlink()
    assert r.base()==now
    (root/'sample.gtc.roots').write_text('AhKdQc\n')
    for gap in [0.4,1.5,float('nan')]:
        entry=struct.pack('>IIIH',0x47544331,20,1,9)+b'20\tAhKdQc'+struct.pack('>if',32,gap)
        (root/'sample.gtc').write_bytes(gzip.compress(entry))
        try: sync['inspect_roots'](root,'sample',20,{'AhKdQc'})
        except ValueError: assert not 0<=gap<=1
        else: assert gap<=1
    assert not sync['wanted'](16,16,50,False)
    assert sync['wanted'](18,16,50,True)
print('Local-only tests passed for visibility, identity, stale output, atomic publication, allowed files, hashes and convergence.')

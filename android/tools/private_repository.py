"""Narrow, noninteractive GitHub publisher for generated study data only."""
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import subprocess as sp
import tempfile

DATA = re.compile(r'(?:online|v1|expanded|three)/index\.tsv|online/[0-9a-f]{64}\.gtz|v1/[0-9a-f]{64}\.zip|expanded/[0-9a-f]{64}\.gtx|three/[0-9a-f]{64}\.gz|sync/progress\.json')
OID = re.compile('[0-9a-f]{40}')
FLAGS = (sp.CREATE_NO_WINDOW | sp.BELOW_NORMAL_PRIORITY_CLASS) if os.name == 'nt' else 0


def require(ok, message):
    if not ok:
        raise ValueError(message)


def git(directory, *args, data=None, env=None, timeout=120):
    cfg = {k:v for k,v in os.environ.items()
           if not k.upper().startswith(('GIT_', 'GCM_', 'GH_'))}
    cfg.update(GIT_TERMINAL_PROMPT='0', GCM_INTERACTIVE='Never', GIT_LFS_SKIP_SMUDGE='1')
    cfg.update(env or {})
    p = sp.run(['git',
                '-c', 'http.followRedirects=false', '-c', 'core.autocrlf=false',
                '-c', 'credential.interactive=false', *args],
               input=data, capture_output=True, cwd=directory, env=cfg, timeout=timeout,
               creationflags=FLAGS)
    if p.returncode:
        raise RuntimeError('Git '+args[0]+' failed. Check private origin, access and network.')
    return p.stdout


def validate_metadata(info, name, number):
    require(info.get('private') is True and info.get('visibility')=='private' and
            info.get('full_name')==name and str(info.get('id'))==str(number) and
            info.get('default_branch')=='main' and not info.get('archived') and
            not info.get('disabled') and not info.get('fork') and
            info.get('permissions',{}).get('push') is True,
            'Private repository identity or permissions changed. Publication paused.')


class Repository:
    def __init__(self, directory, name, number):
        require(re.fullmatch('[A-Za-z0-9-]{1,39}/[A-Za-z0-9_-]{1,100}', name)
                and re.fullmatch('[1-9][0-9]{0,17}',str(number)), 'Invalid private destination')
        self.path=Path(directory).resolve()
        self.name=name
        self.number=str(number)
        self.url='https://github.com/'+name+'.git'

    def verify(self):
        # Use the same GitHub credential helper as git push, only for a fixed HTTPS
        # request to GitHub's metadata API. No interactive fallback, redirects or logging.
        query=('protocol=https\nhost=github.com\npath='+self.name+'.git\n\n').encode()
        auth=git(self.path,'credential','fill',data=query,timeout=25)
        token=next((s[9:] for s in auth.splitlines() if s.startswith(b'password=')),b'')
        require(re.fullmatch(rb'(gh[opus]_|github_pat_)[0-9A-Za-z_]{24,245}',token),
                'Non-interactive GitHub token unavailable')
        c=http.client.HTTPSConnection('api.github.com',timeout=20)
        try:
            c.request('GET','/repos/'+self.name,headers={
                'Authorization':b'Bearer '+token, 'User-Agent':'GTOpen-Private-Publisher',
                'Accept':'application/vnd.github+json','Cache-Control':'no-cache'})
            r=c.getresponse()
            require(r.status==200,'GitHub metadata verification failed: HTTP '+str(r.status))
            validate_metadata(json.loads(r.read(131072)),self.name,self.number)
        finally:
            c.close()

    def text(self,*args):
        return git(self.path,*args).decode('utf-8').strip()

    def base(self):
        require((self.path/'.git').is_dir(),'Separate private data checkout required')
        for opt in [[],['--push']]:
            require(self.text('remote','get-url',*opt,'--all','origin')==self.url,
                    'Unexpected fetch or push destination')
        require(self.text('branch','--show-current')=='main','Private branch mismatch')
        require(not self.text('status','--porcelain','-uno'),'Local changes in private checkout')
        return self.text('rev-parse','HEAD')

    def pull(self):
        head=self.base()
        self.verify()
        git(self.path,'fetch','--no-tags','origin','refs/heads/main:refs/remotes/origin/main',timeout=300)
        if head!=self.text('rev-parse','origin/main'):
            git(self.path,'merge','--ff-only','origin/main',timeout=300)
        return self.base()

    def publish(self, stage, head):
        # Build a tree using a disposable index. No files from the source tree, live
        # checkpoints, APK, credentials or logs can be selected for publication.
        files=[]
        for f in stage.rglob('*'):
            require(not f.is_symlink(),'Unexpected link in staging')
            if f.is_dir(): continue
            path=f.relative_to(stage).as_posix()
            require(DATA.fullmatch(path) and 0<f.stat().st_size<=32<<20,
                    'Unexpected output or excessive file size')
            if path.endswith(('.gtz','.gtx','.gz','.zip')):
                require(hashlib.sha256(f.read_bytes()).hexdigest()==f.stem,'Invalid staged object')
            files.append(path)
        require('sync/progress.json' in files and len(files)>1,'Incomplete release snapshot')
        require(self.base()==head,'Private branch changed during verification')
        with tempfile.TemporaryDirectory(dir=stage.parent) as d:
            env={'GIT_INDEX_FILE':str(Path(d)/'index'),'GIT_WORK_TREE':str(stage),
                 'GIT_DIR':str(self.path/'.git')}
            def run(*args,data=None):
                return git(stage,*args,env=env,data=data,timeout=420).decode().strip()
            run('read-tree',head)
            names=('\0'.join(files)+'\0').encode()
            run('add','--pathspec-from-file=-','--pathspec-file-nul',data=names)
            changed=run('diff','--cached','--name-only','--no-renames',head).splitlines()
            require(set(changed)<=set(files) and 'sync/progress.json' in changed,
                    'Unexpected index entries or unchanged release')
            tree=run('write-tree')
            owner=self.name.split('/')[0]
            commit=run('-c','user.name='+owner,'-c','user.email='+owner+'@users.noreply.github.com',
                       'commit-tree',tree,'-p',head,'-m','Update verified tournament study tables')
            require(OID.fullmatch(commit),'Missing candidate commit')
        # Re-check visibility immediately before the only remote write. Never force push.
        require(self.base()==head,'Private checkout moved')
        self.verify()
        git(self.path,'push','--no-follow-tags','origin',commit+':refs/heads/main',timeout=900)
        require(self.pull()==commit,'Remote branch did not match the staged release')
        return commit

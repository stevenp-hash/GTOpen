"""Exercise queue ordering, old deadlines, checkpoint merging and the actual GTOpen menus."""
from pathlib import Path
import json
import runpy
import tempfile
import time

m=runpy.run_path(str(Path(__file__).with_name('expand-campaign.py')))
from menu_gpu import THREE_STRIDE
np=m['np']
with tempfile.TemporaryDirectory() as tmp:
    base=Path(tmp)
    out=base/'expanded'
    out.mkdir()
    now=time.time()
    plan=dict(boards=['As7h2d'],models=[{}],start=now-120,deadline=now+600)
    (base/'plan.json').write_text(json.dumps(plan))
    def state(name,roots=1):
        (base/'status.json').write_text(json.dumps(dict(state=name,deadline=m['iso'](plan['deadline']),
            heads_up_roots=roots,three_way_flops=1)))
        return m['gate'](base)[1]
    assert not state('running') and not state('exported')
    (base/'release').mkdir()
    for name in ['index.tsv','three.tsv']:
        (base/'release'/name).touch()
    assert not state('exported',0) and state('exported') and not state('exported with errors')
    assert state('exported')
    assert m['wait_for_primary'](base,out)==(plan['deadline'],plan['boards'])
    (base/'STOP').touch()
    assert m['wait_for_primary'](base,out) is None
    (base/'STOP').unlink()
    plan['deadline']=now-1
    (base/'plan.json').write_text(json.dumps(plan))
    assert state('exported') and m['wait_for_primary'](base,out) is None
    db=m['open_db'](out)
    stats=('Dry',['*','Top pair'],np.array([[1.,3.],[.5,.5]]))
    for b in ['As7h2d','As7h2d','Ac7s2h']:
        m['save'](db,2,b,0.9,32,stats)
    m['save'](db,2,'Ks5h4d',1.1,128,None)
    assert db.execute('SELECT n FROM pages').fetchall()==[(2,)]
    assert db.execute('SELECT COUNT(*) FROM results').fetchone()==(3,)
    db.close()
    specs=list(m['scenarios']())
    menus=m['prepare'](out,m['WASM'],specs)
    assert len(menus)==len(set(x.spec['title'] for x in menus))==108
    assert sum(t.seats==3 for t in menus)==24
    for menu in menus:
        assert all(len(h)<=(THREE_STRIDE if menu.seats==3 else 512) for h in menu.hands), (menu.spec['title'], list(map(len,menu.hands)))
        for p,ids,hist,pot,acts in menu.decisions.values():
            assert len(set(acts))==len(acts) and len(acts)>=2
            assert hist.count('Raise')<=1
    print('Original deadline, STOP, export gate, merging, convergence filter and 108 GTOpen menu trees passed')

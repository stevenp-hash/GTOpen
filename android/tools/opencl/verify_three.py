"""Compare a Radeon against completed CPU batches, including the convergence metric."""
import argparse
import collections
import time
import zipfile
from pathlib import Path
from three_gpu import ThreeGPU


def verify(engine,paths,streets=(3,)):
    start=time.perf_counter()
    rows=boards=max_delta=0
    max_gap=0.0
    mismatches=0
    for path in paths:
        by_board=collections.defaultdict(list)
        with zipfile.ZipFile(path) as z:
            for line in z.read('decisions.tsv').decode().splitlines():
                by_board[line.split('\t')[0]].append(line.split('\t'))
        for board,cpu in by_board.items():
            if len(board)//2 not in streets:
                continue
            actual=engine.solve(board,int(cpu[0][6]))
            gpu=[line.split('\t') for line in actual.splitlines()]
            if len(cpu)!=len(gpu):
                raise ValueError(f'Decision count mismatch on {board}')
            for left,right in zip(cpu,gpu):
                if left[:5]!=right[:5] or left[6]!=right[6]:
                    raise ValueError(f'Decision metadata differs on {board}')
                delta=abs(int(left[5].split('|')[0])-int(right[5].split('|')[0]))
                gap=abs(float(left[7])-float(right[7]))
                max_delta=max(max_delta,delta)
                max_gap=max(max_gap,gap)
                mismatches+=int(delta!=0)
                rows+=1
            boards+=1
    print(f'{boards} boards, {rows} decisions in {time.perf_counter()-start:.3f}s, '
          f'{mismatches} differ, max frequency difference {max_delta}/1000, gap difference {max_gap:.7f}% pot',flush=True)
    if boards<8 or max_delta>1 or max_gap>0.001:
        raise ValueError('Failed GTOpen three-player reference check')


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('results',type=Path)
    parser.add_argument('device')
    parser.add_argument('--count',type=int,default=8)
    parser.add_argument('--streets',nargs='+',type=int,choices=(3,4,5),default=[3])
    args=parser.parse_args()
    paths=sorted(args.results.glob('*.zip'),key=lambda p:p.stat().st_mtime)
    verify(ThreeGPU(args.device),paths[:args.count],args.streets)

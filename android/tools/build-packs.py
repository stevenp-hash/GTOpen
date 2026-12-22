"""Build the downloadable GTOpen tables. Run in the repository root with Python 3.10+."""
import argparse
import concurrent.futures
import hashlib
import io
import json
from pathlib import Path
import struct
import subprocess
import time
import zipfile

# Templates for heads-up pots at a nine-handed tournament table. Order is OOP, IP.
# The two opener bands are UTG through LJ (early) and HJ through BTN (late).
# "field" is a non-blind responder, so the opener acts first after the flop.
EARLY = "55+,ATs+,A5s-A4s,KTs+,QTs+,JTs,T9s,AJo+,KQo"
LATE = "22+,A2s+,K8s+,Q9s+,J9s+,T8s+,98s,87s,76s,65s,A9o+,KTo+,QTo+,JTo"
BLIND = "22+,A2s+,K5s+,Q7s+,J8s+,T8s+,97s+,87s,76s,65s,54s,A7o+,K9o+,QTo+,JTo"
FLAT = "55-JJ,QQ:0.35,ATs-AQs,KJs+,QJs,JTs,T9s,98s,AQo"
WIDE = "33-JJ,QQ:0.35,A7s-AQs,A5s-A2s,KTs+,QTs+,JTs,T9s,98s,87s,76s,AJo-AQo,KQo"
DEFEND = "22-TT,A2s-AJs,K7s+,Q8s+,J8s+,T8s+,97s+,87s,76s,65s,54s,ATo-AQo,KTo+,QTo+,JTo"
DEFEND_LATE = "22-99,TT:0.5,A2s-AJs,K4s+,Q6s+,J7s+,T7s+,96s+,86s+,75s+,64s+,54s,A5o-AJo,K9o+,Q9o+,J9o+,T9o,98o"
TIGHT3 = "TT+,AQs+,AKo,A5s-A4s,KQs:0.5"
LATE3 = "88+,AJs+,AKo,AQo:0.5,A5s-A3s,KJs+,QJs,JTs"
CALL3 = "77-JJ,QQ:0.5,AJs+,KQs,AQo,AKo:0.25"
CALL3_LATE = "55-JJ,QQ:0.5,ATs+,KJs+,QJs,JTs,T9s,AQo,AKo:0.25"
# (dead chips including the BB ante, three-bet total, SRP ranges, three-bet ranges)
PROFILES = {
    "early-field": (2.5, 6.6, (EARLY, FLAT), (CALL3, TIGHT3)),
    "late-field": (2.5, 6.6, (LATE, WIDE), (CALL3_LATE, LATE3)),
    "early-sb": (2.0, 7.5, (FLAT, EARLY), (TIGHT3, CALL3)),
    "late-sb": (2.0, 7.5, (WIDE, LATE), (LATE3, CALL3_LATE)),
    "early-bb": (1.5, 7.5, (DEFEND, EARLY), ("99+,AQs+,AKo,A5s-A4s", CALL3)),
    "late-bb": (1.5, 7.5, (DEFEND_LATE, LATE), ("88+,AJs+,AQo+,A5s-A2s,KTs+,QJs,JTs,T9s", CALL3_LATE)),
    "blinds": (1.0, 6.6, (BLIND, DEFEND_LATE), (CALL3_LATE, "77+,ATs+,AQo+,A5s-A2s,KTs+,QTs+,JTs,T9s")),
}
BOARDS = "As7h2d Ks8h2d Qd8d3c Kh7s7d Ah9c3c 9s8s7d QsJs9s 6d5s4c".split()
DEST = Path("android/packs/v1")


def plans():
    for depth in (20, 30, 12, 8, 50, 100):
        for kind in ("three", "single"):
            # At 30 BB+, 3.5 pots covers all three half-pot bets in an SRP.
            if kind == "single" and depth > 30:
                continue
            for profile, (dead, size, single, three) in PROFILES.items():
                paid, ranges = (2.2, single) if kind == "single" else (4.4 if depth == 8 else size, three)
                pot = round(2 * paid + dead, 2)
                yield f"{kind}-{profile}-{depth}", depth, pot, paid, *ranges


def valid(raw, depth):
    if not raw.is_file():
        return False
    with raw.open("rb") as src:
        data = src.read(13)
        src.seek(-1, 2)
        if len(data) != 13 or src.read(1) != b"\0":
            return False
        magic, stack, iterations, gap = struct.unpack("<4sBIf", data)
        return magic == b"GTX1" and depth == stack and iterations >= 36 and 0 <= gap <= 1


def solve(plan):
    name, depth, pot, paid, oop, ip = plan
    path = args.work / (name + f"-to-{paid}" if depth == 8 and paid == 4.4 else name)
    raw = path / "raw"
    raw.mkdir(parents=True, exist_ok=True)
    config = json.dumps([plan, BOARDS, args.stamp], sort_keys=True)
    recipe = path / "recipe.json"
    if recipe.exists() and recipe.read_text() != config:
        raise ValueError("Changed solve inputs. Use a new --work directory.")
    recipe.write_text(config)
    # Only promote a completed process's outputs. Interrupted solves can be resumed.
    pending = path / "pending"
    for iterations in (36, 72, 144):
        todo = [b for b in BOARDS if not valid(raw/f"{depth}-{b}.raw", depth)]
        if not todo:
            break
        command = [*args.command, str(pending), str(depth), str(iterations), "--pack",
                   str(pot), str(paid), oop, ip, *todo]
        with (path / "solver.log").open("a") as log:
            subprocess.run(command, stderr=log, check=True)
        for board in todo:
            result = pending/f"{depth}-{board}.raw"
            if valid(result, depth):
                result.replace(raw/result.name)
    if not all(valid(raw/f"{depth}-{b}.raw", depth) for b in BOARDS):
        raise ValueError(f"Unconverged boards for {name}")
    tables = path / "tables"
    subprocess.run(["java","-Xmx512m","-cp",str(args.work/"classes"),
                    "org.gtopen.coach.core.PackTextures",str(raw),str(tables)],check=True,stdout=subprocess.PIPE)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as z:
        for page in sorted(tables.glob("*.tsv")):
            if not page.stat().st_size:
                raise ValueError(f"No useful reach for {name}/{page.name}")
            info = zipfile.ZipInfo(page.name)
            z.writestr(info,page.read_bytes(),compress_type=zipfile.ZIP_DEFLATED)
    data = buf.getvalue()
    digest = hashlib.sha256(data).hexdigest()
    (DEST/f"{digest}.zip").write_bytes(data)
    return f"{name}\t{len(data)}\t{digest}"


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--work",type=Path,default=Path("target/texture-packs"))
    parser.add_argument("--jobs",type=int,default=2)
    parser.add_argument("--wasm",type=Path)
    parser.add_argument("--native",type=Path,default=Path("target/release/examples/android_textures"))
    args = parser.parse_args()
    if not 1 <= args.jobs <= 16:
        parser.error("Use 1-16 workers")
    args.command = ["node","--no-warnings","android/tools/solve-textures.mjs",str(args.wasm)] if args.wasm else [str(args.native)]
    args.stamp = hashlib.sha256(Path("crates/solver/examples/android_textures.rs").read_bytes()).hexdigest()
    args.work.mkdir(parents=True,exist_ok=True)
    DEST.mkdir(parents=True,exist_ok=True)
    sources = sorted(Path("android/src/main/java/org/gtopen/coach/core").glob("*.java"))
    subprocess.run(["javac","--release","17","-encoding","UTF-8","-d",str(args.work/"classes"),
                    *map(str,sources),"android/tools/PackTextures.java"],check=True)
    start = time.monotonic()
    rows = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        work = {pool.submit(solve,p):p[0] for p in plans()}
        for future in concurrent.futures.as_completed(work):
            rows.append(future.result())
            print(f"{len(rows)}/{len(work)} {work[future]} {time.monotonic()-start:.1f}s",flush=True)
    index = DEST/"index.tsv"
    temp = args.work/"index.new"
    temp.write_bytes(("\n".join(sorted(rows))+"\n").encode("ascii"))
    temp.replace(index)

"""Minimal FastAPI server implementing the endpoints used by the Android app.

Run:
    source scripts/env.sh
    python -m vloc.server.app
    # or: uvicorn vloc.server.app:app --host 127.0.0.1 --port 6666

The app reaches this through ``adb reverse tcp:6666 tcp:6666``.
"""

from __future__ import annotations

# FastAPI uses Depends/File in default arguments by design.
# ruff: noqa: B008
import json
import math
import multiprocessing as mp
import secrets
import shutil
import zipfile
from datetime import datetime, timezone
from pathlib import Path

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from PIL import Image
from starlette.concurrency import run_in_threadpool

from ..config import PROJECT_ROOT, Config
from ..localization.map_data import MapData
from ..logging_utils import get_logger, setup_logging
from ..mapping.pipeline import MappingPipeline

logger = get_logger(__name__)

SERVER_ROOT = PROJECT_ROOT / "data" / "server"
CASES = SERVER_ROOT / "cases"
UPLOADS = SERVER_ROOT / "uploads"
RUNS = SERVER_ROOT / "runs"
USERS_FILE = SERVER_ROOT / "users.json"
DOWNLOADS_FILE = SERVER_ROOT / "downloads.json"

app = FastAPI(title="VLOC Guide server", version="0.1.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


def _read_json(path: Path, default):
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return default


def _write_json(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")


def _case_info(case_id: str) -> dict:
    info = _read_json(CASES / case_id / "info.json", None)
    if info is None:
        raise HTTPException(404, "case not found")
    return info


def _user(authorization: str | None = Header(default=None)) -> dict:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(401, "missing bearer token")
    token = authorization.split(" ", 1)[1].strip()
    users = _read_json(USERS_FILE, {})
    if token not in users:
        raise HTTPException(401, "bad token")
    return users[token]


def _haversine(lat1, lon1, lat2, lon2) -> float:
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def _thumb(src: Path, dst: Path, long_side: int = 360) -> None:
    with Image.open(src) as im:
        im = im.convert("RGB")
        im.thumbnail((long_side, long_side), Image.LANCZOS)
        dst.parent.mkdir(parents=True, exist_ok=True)
        im.save(dst, quality=85)


def _seed_demo() -> None:
    case_dir = CASES / "demo"
    if (case_dir / "map.bin").exists():
        return
    src = PROJECT_ROOT / "data" / "runs" / "south-building" / "map.bin"
    if not src.exists():
        # Fresh clone: use the map shipped inside the Android assets so the
        # server still has a usable demo without downloading the full dataset.
        src = PROJECT_ROOT / "android" / "app" / "src" / "main" / "assets" / "demo_map.bin"
    if not src.exists():
        logger.warning("demo map not found; skipping seed")
        return
    case_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, case_dir / "map.bin")
    m = MapData.load(src)
    (case_dir / "ref.jpg").write_bytes(m.ref_image)
    _thumb(case_dir / "ref.jpg", case_dir / "thumb.jpg")
    info = {
        "id": "demo",
        "name": m.name or "South Building",
        "owner": "demo",
        "visibility": "public",
        "lat": 30.29,
        "lon": 120.07,
        "created": datetime.now(timezone.utc).isoformat(),
        "status": "ready",
        "width": m.camera.width,
        "height": m.camera.height,
        "rotation": m.rotation,
        "num_points": m.num_unique_points,
        "has_map": True,
    }
    _write_json(case_dir / "info.json", info)
    logger.info("seeded demo case (%d points)", m.num_unique_points)


@app.on_event("startup")
def startup() -> None:
    setup_logging()
    for d in (SERVER_ROOT, CASES, UPLOADS, RUNS):
        d.mkdir(parents=True, exist_ok=True)
    _seed_demo()


@app.get("/api/health")
def health() -> dict:
    return {"ok": True, "service": "vloc-guide", "version": "0.1.0"}


@app.post("/api/register")
def register() -> dict:
    users = _read_json(USERS_FILE, {})
    token = "dev_" + secrets.token_hex(16)
    user = {
        "nickname": "机主" + token[-4:],
        "device": token,
        "created": datetime.now(timezone.utc).isoformat(),
    }
    users[token] = user
    _write_json(USERS_FILE, users)
    return {"token": token, "user": user}


@app.get("/api/me")
def me(user: dict = Depends(_user)) -> dict:
    return user


@app.patch("/api/me")
def patch_me(payload: dict, user: dict = Depends(_user)) -> dict:
    nickname = str(payload.get("nickname", "")).strip()[:40]
    if not nickname:
        raise HTTPException(400, "nickname required")
    users = _read_json(USERS_FILE, {})
    token = next((t for t, u in users.items() if u == user), None)
    if token is None:
        raise HTTPException(401, "bad token")
    users[token]["nickname"] = nickname
    _write_json(USERS_FILE, users)
    return users[token]


@app.get("/api/cases")
def list_cases(
    scope: str = "all",
    lat: float | None = None,
    lon: float | None = None,
    radius: float = 500.0,
    user: dict = Depends(_user),
) -> list[dict]:
    out = []
    for case_dir in CASES.iterdir():
        if not case_dir.is_dir():
            continue
        info = _read_json(case_dir / "info.json", None)
        if not info or info.get("status") != "ready":
            continue
        if scope == "mine" and info.get("owner") != user.get("nickname"):
            continue
        if scope == "nearby":
            if lat is None or lon is None:
                continue
            if _haversine(lat, lon, info.get("lat", 0), info.get("lon", 0)) * 1000 > radius:
                continue
        out.append(info)
    out.sort(key=lambda c: c.get("created", ""), reverse=True)
    return out


@app.get("/api/cases/{case_id}")
def get_case(case_id: str, user: dict = Depends(_user)) -> dict:
    return _case_info(case_id)


@app.get("/api/cases/{case_id}/{kind}")
def get_case_file(case_id: str, kind: str, user: dict = Depends(_user)):
    _case_info(case_id)
    if kind not in {"map", "ref", "thumb"}:
        raise HTTPException(404, "unknown file")
    name = {"map": "map.bin", "ref": "ref.jpg", "thumb": "thumb.jpg"}[kind]
    path = CASES / case_id / name
    if not path.exists():
        raise HTTPException(404, "file missing")
    return FileResponse(path)


def _unzip_frames(zip_path: Path, out_dir: Path) -> int:
    out_dir.mkdir(parents=True, exist_ok=True)
    count = 0
    with zipfile.ZipFile(zip_path) as zf:
        for member in zf.infolist():
            if member.is_dir():
                continue
            suffix = Path(member.filename).suffix.lower()
            if suffix not in {".jpg", ".jpeg", ".png"}:
                continue
            name = f"frame_{count:06d}{suffix}"
            with zf.open(member) as src, open(out_dir / name, "wb") as dst:
                shutil.copyfileobj(src, dst)
            count += 1
    return count


def _mapping_child(case_id: str, meta: dict, ref_path: Path, frames_zip: Path, conn) -> None:
    try:
        info = _build_from_upload(case_id, meta, ref_path, frames_zip)
        conn.send(("ok", info))
    except BaseException as exc:  # the child must report every failure
        try:
            conn.send(("error", f"{type(exc).__name__}: {exc}"))
        except Exception as send_exc:  # noqa: BLE001
            logger.warning("could not send mapping error to parent: %s", send_exc)
        raise
    finally:
        conn.close()


def _run_mapping_isolated(case_id: str, meta: dict, ref_path: Path, frames_zip: Path) -> dict:
    """Run the heavy mapper in a child process.

    COLMAP/poselib can abort the whole interpreter on degenerate frames.  Doing
    the job out of process keeps the HTTP server alive and lets the app receive
    a normal 500 instead of a connection reset.
    """
    ctx = mp.get_context("spawn")
    recv_conn, send_conn = ctx.Pipe(duplex=False)
    proc = ctx.Process(
        target=_mapping_child,
        args=(case_id, meta, ref_path, frames_zip, send_conn),
        daemon=True,
        name=f"vloc-map-{case_id}",
    )
    proc.start()
    send_conn.close()
    try:
        proc.join(timeout=900)
        if proc.is_alive():
            proc.terminate()
            proc.join(timeout=10)
            raise RuntimeError("建图超时（>900s）")
        if recv_conn.poll(5):
            try:
                status, payload = recv_conn.recv()
            except EOFError:
                status, payload = "error", (
                    f"建图进程异常退出 (exit {proc.exitcode})，"
                    "可能是帧质量不足或视角变化太小"
                )
        else:
            status, payload = "error", f"建图进程异常退出 (exit {proc.exitcode})"
    finally:
        recv_conn.close()
    if status != "ok":
        raise RuntimeError(payload)
    return payload


def _build_from_upload(case_id: str, meta: dict, ref_path: Path, frames_zip: Path) -> dict:
    work = UPLOADS / case_id
    frames_dir = work / "frames"
    count = _unzip_frames(frames_zip, frames_dir)
    if count < 10:
        raise RuntimeError(f"only {count} frames uploaded; need at least 10")
    cfg = Config.load(PROJECT_ROOT / "configs" / "default.yaml")
    run_dir = RUNS / f"server_{case_id}"
    result = MappingPipeline(cfg).run(
        image_dir=frames_dir,
        reference=ref_path,
        output_dir=run_dir,
        select=True,
        overwrite=True,
        name=str(meta.get("name") or "手机案例")[:40],
        rotation=meta.get("rotation"),
    )
    case_dir = CASES / case_id
    case_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(result.map_path, case_dir / "map.bin")
    m = MapData.load(result.map_path)
    (case_dir / "ref.jpg").write_bytes(m.ref_image)
    _thumb(case_dir / "ref.jpg", case_dir / "thumb.jpg")
    info = {
        "id": case_id,
        "name": m.name or "手机案例",
        "owner": str(meta.get("owner") or "device"),
        "visibility": str(meta.get("visibility") or "public"),
        "lat": float(meta.get("lat") or 0.0),
        "lon": float(meta.get("lon") or 0.0),
        "created": datetime.now(timezone.utc).isoformat(),
        "status": "ready",
        "width": m.camera.width,
        "height": m.camera.height,
        "rotation": m.rotation,
        "num_points": m.num_unique_points,
        "has_map": True,
    }
    _write_json(case_dir / "info.json", info)
    return info


@app.post("/api/cases")
async def create_case(
    meta: str = Form(...),
    ref: UploadFile = File(...),
    frames: UploadFile = File(...),
    user: dict = Depends(_user),
) -> dict:
    try:
        payload = json.loads(meta)
    except Exception as exc:
        raise HTTPException(400, f"bad meta: {exc}") from exc
    payload.setdefault("owner", user.get("nickname"))
    case_id = "c_" + secrets.token_hex(8)
    work = UPLOADS / case_id
    work.mkdir(parents=True, exist_ok=True)
    ref_path = work / "ref.jpg"
    zip_path = work / "frames.zip"
    ref_path.write_bytes(await ref.read())
    zip_path.write_bytes(await frames.read())
    try:
        info = await run_in_threadpool(
            _run_mapping_isolated, case_id, payload, ref_path, zip_path
        )
    except Exception as exc:
        logger.exception("mapping upload failed")
        shutil.rmtree(CASES / case_id, ignore_errors=True)
        raise HTTPException(500, f"建图失败: {exc}") from exc
    return info


@app.delete("/api/cases/{case_id}")
def delete_case(case_id: str, user: dict = Depends(_user)) -> dict:
    info = _case_info(case_id)
    if info.get("owner") != user.get("nickname"):
        raise HTTPException(403, "only the owner can delete this case")
    shutil.rmtree(CASES / case_id, ignore_errors=True)
    shutil.rmtree(RUNS / f"server_{case_id}", ignore_errors=True)
    shutil.rmtree(UPLOADS / case_id, ignore_errors=True)
    data = _read_json(DOWNLOADS_FILE, {})
    for records in data.values():
        records[:] = [r for r in records if r.get("id") != case_id]
    _write_json(DOWNLOADS_FILE, data)
    logger.info("deleted case %s by %s", case_id, user.get("nickname"))
    return {"ok": True, "id": case_id}

@app.patch("/api/cases/{case_id}")
def patch_case(case_id: str, payload: dict, user: dict = Depends(_user)) -> dict:
    info = _case_info(case_id)
    if "name" in payload:
        name = str(payload["name"]).strip()[:40]
        if name:
            info["name"] = name
    if "visibility" in payload:
        info["visibility"] = str(payload["visibility"])
    _write_json(CASES / case_id / "info.json", info)
    return info


@app.post("/api/cases/{case_id}/download")
def mark_download(case_id: str, user: dict = Depends(_user)) -> dict:
    info = _case_info(case_id)
    data = _read_json(DOWNLOADS_FILE, {})
    user_key = user.get("device", "device")
    records = data.setdefault(user_key, [])
    records = [r for r in records if r.get("id") != case_id]
    records.insert(0, {
        "id": case_id,
        "name": info.get("name", ""),
        "time": datetime.now(timezone.utc).isoformat(),
        "owner": info.get("owner", ""),
    })
    data[user_key] = records[:200]
    _write_json(DOWNLOADS_FILE, data)
    return {"ok": True}


@app.get("/api/downloads")
def downloads(user: dict = Depends(_user)) -> list[dict]:
    data = _read_json(DOWNLOADS_FILE, {})
    return data.get(user.get("device", "device"), [])


def _main() -> None:
    import argparse
    import os

    import uvicorn

    parser = argparse.ArgumentParser(description="VLOC Guide REST server")
    parser.add_argument("--host", default=os.environ.get("VLOC_HOST", "127.0.0.1"))
    parser.add_argument(
        "--port", type=int, default=int(os.environ.get("VLOC_PORT", "6666"))
    )
    args = parser.parse_args()
    uvicorn.run(app, host=args.host, port=args.port)


if __name__ == "__main__":
    _main()

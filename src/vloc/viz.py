"""Visualisation helpers: 2D overlays, 3D point cloud and sequence GIF."""

from __future__ import annotations

import json
import tempfile
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

from .config import Config
from .geometry.camera import Camera
from .geometry.guidance import GuidanceResult
from .geometry.pose import Pose
from .localization.map_data import MapData
from .localization.pipeline import LocalizationPipeline
from .logging_utils import get_logger

logger = get_logger(__name__)

FONT_PATH = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
GREEN = (0, 230, 120)
ORANGE = (255, 170, 0)
RED = (255, 80, 80)
BLUE = (80, 160, 255)


def _font(size: int) -> ImageFont.FreeTypeFont:
    try:
        return ImageFont.truetype(FONT_PATH, size)
    except Exception:  # noqa: BLE001
        return ImageFont.load_default()


def _pil_rgb(path: str | Path) -> Image.Image:
    from .image_io import read_image

    bgr = read_image(path, grayscale=False)
    return Image.fromarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB))


def _frustum_segments(pose: Pose, camera: Camera, scale: float):
    K = camera.K()
    fx, fy = K[0, 0], K[1, 1]
    cx, cy = K[0, 2], K[1, 2]
    W, H = camera.width, camera.height
    corners_cam = np.array(
        [
            [(0 - cx) / fx * scale, (0 - cy) / fy * scale, scale],
            [(W - 1 - cx) / fx * scale, (0 - cy) / fy * scale, scale],
            [(W - 1 - cx) / fx * scale, (H - 1 - cy) / fy * scale, scale],
            [(0 - cx) / fx * scale, (H - 1 - cy) / fy * scale, scale],
        ],
        dtype=np.float64,
    )
    corners_world = (corners_cam - pose.t) @ pose.R
    center = pose.center
    segments = [(center, p) for p in corners_world]
    segments += [(corners_world[i], corners_world[(i + 1) % 4]) for i in range(4)]
    return segments


def _panel(
    base: Image.Image,
    title: str,
    lines: list[str],
    accent: tuple[int, int, int],
) -> Image.Image:
    overlay = Image.new("RGBA", base.size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)
    fs = max(16, int(base.height * 0.020))
    tfs = int(fs * 1.3)
    font, tfont = _font(fs), _font(tfs)
    pad = int(fs * 0.8)
    line_h = int(fs * 1.55)
    widths = [draw.textbbox((0, 0), line, font=font)[2] for line in lines]
    widths.append(draw.textbbox((0, 0), title, font=tfont)[2])
    width = max(widths) + 2 * pad
    height = (len(lines) + 1) * line_h + 2 * pad
    x0, y0 = pad, pad
    x1, y1 = x0 + width, y0 + height
    draw.rounded_rectangle(
        [x0, y0, x1, y1], radius=pad, fill=(12, 15, 22, 225),
        outline=accent + (255,), width=2,
    )
    draw.rectangle([x0, y0, x0 + 6, y1], fill=accent + (255,))
    draw.text((x0 + pad, y0 + pad // 2), title, font=tfont, fill=(255, 255, 255, 255))
    for i, line in enumerate(lines):
        draw.text(
            (x0 + pad, y0 + pad + line_h + i * line_h),
            line, font=font, fill=(225, 232, 240, 255),
        )
    return Image.alpha_composite(base.convert("RGBA"), overlay).convert("RGB")


def draw_overlay(
    image_path: str | Path,
    out_path: str | Path,
    guidance: dict,
    *,
    inlier_keypoints: np.ndarray | None = None,
    status: str = "ok",
    tracking: bool = False,
    num_matches: int = 0,
    num_inliers: int = 0,
    mean_reproj: float = 0.0,
    title: str | None = None,
    max_side: int = 1600,
) -> Path:
    img = _pil_rgb(image_path)
    w0, h0 = img.size
    if max(w0, h0) > max_side:
        img.thumbnail((max_side, max_side), Image.LANCZOS)
    sx, sy = img.width / w0, img.height / h0

    overlay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)

    # reference ghost quad
    quad = guidance.get("ref_quad") if guidance else None
    if quad:
        pts = [(float(p[0]) * sx, float(p[1]) * sy) for p in quad]
        limit = 6 * max(img.size)
        if all(-limit < x < limit and -limit < y < limit for x, y in pts):
            draw.polygon(pts, fill=ORANGE + (35,))
            width = max(3, int(img.height * 0.004))
            draw.line(pts + [pts[0]], fill=ORANGE + (255,), width=width, joint="curve")

    if inlier_keypoints is not None and len(inlier_keypoints):
        radius = max(3, int(img.height * 0.0035))
        width = max(2, radius // 2)
        for x, y in inlier_keypoints:
            cx, cy = float(x) * sx, float(y) * sy
            draw.ellipse(
                [cx - radius, cy - radius, cx + radius, cy + radius],
                outline=GREEN + (235,), width=width,
            )

    accent = GREEN if status == "ok" else ORANGE if status == "lost" else RED
    lines = [
        f"方式: {'KLT 跟踪' if tracking else 'XFeat 重定位'}",
        f"匹配 / 内点: {num_matches} / {num_inliers}",
        f"重投影误差: {mean_reproj:.2f} px",
    ]
    if guidance:
        lines += [
            f"距离: {guidance.get('dist', 0.0):.3f}  (ref_depth 单位)",
            (f"光轴夹角: {guidance.get('angle_deg', 0.0):.1f}°"
            f"   翻滚: {guidance.get('roll_deg', 0.0):.1f}°"),
            f"提示: {' / '.join(guidance.get('tips', [])) or '-'}",
        ]
    else:
        lines.append("提示: -")
    title = title or f"状态: {'定位成功' if status == 'ok' else '丢失' if status == 'lost' else '错误'}"
    img = Image.alpha_composite(img.convert("RGBA"), overlay).convert("RGB")
    img = _panel(img, title, lines, accent)

    draw = ImageDraw.Draw(img)
    legend_font = _font(max(14, int(img.height * 0.016)))
    legend = "绿点 = 重定位内点    橙框 = 参考视角画面"
    tw = draw.textbbox((0, 0), legend, font=legend_font)[2]
    hh = draw.textbbox((0, 0), legend, font=legend_font)[3]
    pad = int(img.height * 0.012)
    draw.rounded_rectangle(
        [img.width - tw - 3 * pad, img.height - hh - 3 * pad, img.width - pad, img.height - pad],
        radius=pad, fill=(12, 15, 22, 190),
    )
    draw.text(
        (img.width - tw - 2 * pad, img.height - hh - 2 * pad),
        legend, font=legend_font, fill=(235, 240, 245),
    )

    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path, quality=92)
    return out_path


def draw_result_overlay(image_path: str | Path, result, out_path: str | Path) -> Path:
    g = result.guidance or {}
    return draw_overlay(
        image_path,
        out_path,
        g,
        inlier_keypoints=None,
        status=result.status,
        tracking=result.tracking,
        num_matches=result.num_matches,
        num_inliers=result.num_inliers,
        mean_reproj=result.mean_reproj_error,
        max_side=1000,
    )


def _load_rec(map_path: Path):
    try:
        import pycolmap

        sfm = map_path.parent / "sfm"
        if sfm.exists():
            return pycolmap.Reconstruction(str(sfm))
    except Exception as exc:  # noqa: BLE001
        logger.warning("Could not load SfM reconstruction for viz: %s", exc)
    return None


def plot_map_3d(
    map_data: MapData,
    out_path: str | Path,
    rec=None,
    query_pose: Pose | None = None,
    query_camera: Camera | None = None,
) -> Path:
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    from matplotlib.lines import Line2D

    matplotlib.rcParams["font.sans-serif"] = ["Noto Sans CJK SC", "DejaVu Sans"]
    matplotlib.rcParams["axes.unicode_minus"] = False

    pts = map_data.points
    colors_plot = map_data.colors
    if len(pts) > 20000:
        idx = np.random.default_rng(0).choice(len(pts), 20000, replace=False)
        pts_plot = pts[idx]
        colors_plot = None if colors_plot is None else colors_plot[idx]
    else:
        pts_plot = pts
    depth = (pts_plot @ map_data.ref_pose.R.T + map_data.ref_pose.t)[:, 2]
    scale = max(map_data.ref_depth * 0.18, 1e-3)

    fig = plt.figure(figsize=(12, 9))
    ax = fig.add_subplot(111, projection="3d")
    if colors_plot is not None:
        sc = ax.scatter(
            pts_plot[:, 0], pts_plot[:, 1], pts_plot[:, 2],
            c=colors_plot.astype(np.float32) / 255.0,
            s=1.8, alpha=0.85, depthshade=False,
        )
        colorbar = False
    else:
        sc = ax.scatter(
            pts_plot[:, 0], pts_plot[:, 1], pts_plot[:, 2],
            c=np.clip(depth, 0, np.percentile(depth, 95)),
            cmap="viridis", s=1.8, alpha=0.55, depthshade=False,
        )
        colorbar = True

    all_xyz = [pts_plot]
    if rec is not None:
        reg = [im for im in rec.images.values() if im.has_pose]
        centers = np.array([np.asarray(im.projection_center()) for im in reg])
        if len(centers):
            all_xyz.append(centers)
            ax.scatter(centers[:, 0], centers[:, 1], centers[:, 2],
                       c="tab:blue", s=24, alpha=0.9, depthshade=False)
            ordered = sorted(reg, key=lambda im: im.name)
            ordered = [im for im in ordered if im.name != "reference.jpg"]
            if len(ordered) > 1:
                traj = np.array([np.asarray(im.projection_center()) for im in ordered])
                ax.plot(traj[:, 0], traj[:, 1], traj[:, 2],
                        color="tab:blue", lw=1.0, alpha=0.45)

    for p0, p1 in _frustum_segments(map_data.ref_pose, map_data.camera, scale):
        ax.plot([p0[0], p1[0]], [p0[1], p1[1]], [p0[2], p1[2]],
                color="tab:red", lw=2.0)
    if query_pose is not None and query_camera is not None:
        for p0, p1 in _frustum_segments(query_pose, query_camera, scale):
            ax.plot([p0[0], p1[0]], [p0[1], p1[1]], [p0[2], p1[2]],
                    color="tab:green", lw=2.0)
        all_xyz.append(query_pose.center[None])

    xyz = np.concatenate(all_xyz, axis=0)
    lo = np.percentile(xyz, 1, axis=0)
    hi = np.percentile(xyz, 99, axis=0)
    pad = np.maximum((hi - lo) * 0.15, 1e-3)
    ax.set_xlim(lo[0] - pad[0], hi[0] + pad[0])
    ax.set_ylim(lo[1] - pad[1], hi[1] + pad[1])
    ax.set_zlim(lo[2] - pad[2], hi[2] + pad[2])
    ax.set_box_aspect((hi[0] - lo[0] + 2 * pad[0],
                       hi[1] - lo[1] + 2 * pad[1],
                       hi[2] - lo[2] + 2 * pad[2]))
    ax.set_xlabel("X")
    ax.set_ylabel("Y")
    ax.set_zlabel("Z")
    ax.view_init(elev=20, azim=-65)
    ax.set_title(
        f"地图点云 {map_data.num_unique_points} 点 / {len(map_data)} 条目\n"
        + ("点云=真实图像颜色  " if colors_plot is not None else "")
        + "红=参考相机  绿=查询相机  蓝=建图相机"
    )
    handles = [
        Line2D([0], [0], marker="o", color="w", markerfacecolor="tab:blue",
               markersize=6, label="建图相机中心"),
        Line2D([0], [0], color="tab:red", lw=2, label="参考相机"),
        Line2D([0], [0], color="tab:green", lw=2, label="查询相机"),
    ]
    ax.legend(handles=handles, loc="upper right")
    if colorbar:
        fig.colorbar(sc, ax=ax, shrink=0.6, label="参考相机深度")
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    fig.savefig(out_path, dpi=150, bbox_inches="tight")
    plt.close(fig)
    return out_path


def write_plotly_html(
    map_data: MapData,
    out_path: str | Path,
    rec=None,
    query_pose: Pose | None = None,
    query_camera: Camera | None = None,
) -> Path | None:
    try:
        import plotly.graph_objects as go
    except Exception:  # noqa: BLE001
        logger.warning("plotly not available; skipping interactive HTML")
        return None

    pts = map_data.points
    colors_plot = map_data.colors
    if len(pts) > 20000:
        idx = np.random.default_rng(0).choice(len(pts), 20000, replace=False)
        pts = pts[idx]
        colors_plot = None if colors_plot is None else colors_plot[idx]
    depth = (pts @ map_data.ref_pose.R.T + map_data.ref_pose.t)[:, 2]
    scale = max(map_data.ref_depth * 0.18, 1e-3)
    if colors_plot is not None:
        point_marker = {
            "size": 1.8,
            "color": [f"rgb({int(r)},{int(g)},{int(b)})" for r, g, b in colors_plot],
            "opacity": 0.85,
        }
    else:
        point_marker = {
            "size": 1.8, "color": depth, "colorscale": "Viridis", "opacity": 0.7,
            "colorbar": {"title": "depth"},
        }
    traces = [
        go.Scatter3d(
            x=pts[:, 0], y=pts[:, 1], z=pts[:, 2], mode="markers",
            marker=point_marker, name="map points",
        )
    ]

    def add_segments(segments, color, name):
        xs, ys, zs = [], [], []
        for p0, p1 in segments:
            xs += [p0[0], p1[0], None]
            ys += [p0[1], p1[1], None]
            zs += [p0[2], p1[2], None]
        traces.append(go.Scatter3d(x=xs, y=ys, z=zs, mode="lines",
                                   line={"color": color, "width": 4}, name=name))

    add_segments(_frustum_segments(map_data.ref_pose, map_data.camera, scale),
                 "red", "reference camera")
    if query_pose is not None and query_camera is not None:
        add_segments(_frustum_segments(query_pose, query_camera, scale),
                     "lime", "query camera")

    if rec is not None:
        reg = [im for im in rec.images.values() if im.has_pose]
        centers = np.array([np.asarray(im.projection_center()) for im in reg])
        if len(centers):
            traces.append(go.Scatter3d(
                x=centers[:, 0], y=centers[:, 1], z=centers[:, 2],
                mode="markers", marker={"size": 3, "color": "deepskyblue"}, name="mapping cameras",
            ))
            ordered = sorted(reg, key=lambda im: im.name)
            ordered = [im for im in ordered if im.name != "reference.jpg"]
            if len(ordered) > 1:
                traj = np.array([np.asarray(im.projection_center()) for im in ordered])
                traces.append(go.Scatter3d(
                    x=traj[:, 0], y=traj[:, 1], z=traj[:, 2], mode="lines",
                    line={"color": "deepskyblue", "width": 2}, name="trajectory",
                ))

    fig = go.Figure(data=traces)
    fig.update_layout(
        title=f"VLOCMAP1 — {map_data.num_unique_points} unique points",
        paper_bgcolor="rgb(14,16,22)",
        font={"color": "white"},
        scene={
            "aspectmode": "data",
            "xaxis": {"title": "X", "backgroundcolor": "rgb(20,22,30)"},
            "yaxis": {"title": "Y", "backgroundcolor": "rgb(20,22,30)"},
            "zaxis": {"title": "Z", "backgroundcolor": "rgb(20,22,30)"},
        },
        legend={"itemsizing": "constant"},
        margin={"l": 0, "r": 0, "t": 40, "b": 0},
    )
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    fig.write_html(str(out_path), include_plotlyjs=True)
    return out_path


def make_summary(
    map_data: MapData,
    reference_image: Image.Image,
    query_overlay_path: str | Path,
    map3d_path: str | Path,
    out_path: str | Path,
    guidance: GuidanceResult,
    title: str,
) -> Path:
    W, gap, header, caption = 1800, 24, 86, 42
    col_w = (W - 3 * gap) // 2
    left_h = int(col_w * 0.72)
    map_h = 760
    H = header + left_h + caption + gap + map_h + gap
    canvas = Image.new("RGB", (W, H), (18, 20, 26))
    draw = ImageDraw.Draw(canvas)
    title_font = _font(34)
    cap_font = _font(24)
    draw.text((gap, 24), title, font=title_font, fill=(240, 245, 250))

    def place(im: Image.Image, box_w: int, box_h: int) -> Image.Image:
        im = ImageOps.exif_transpose(im).convert("RGB")
        return ImageOps.contain(im, (box_w, box_h))

    ref = place(reference_image, col_w, left_h)
    canvas.paste(ref, (gap + (col_w - ref.width) // 2, header + (left_h - ref.height) // 2))
    draw.text((gap + 8, header + left_h + 6), "参考照片", font=cap_font, fill=(200, 210, 220))

    qx = 2 * gap + col_w
    q = place(Image.open(query_overlay_path), col_w, left_h)
    canvas.paste(q, (qx + (col_w - q.width) // 2, header + (left_h - q.height) // 2))
    draw.text((qx + 8, header + left_h + 6),
              f"查询帧：{' / '.join(guidance.tips)}",
              font=cap_font, fill=(200, 210, 220))

    m3 = place(Image.open(map3d_path), W - 2 * gap, map_h)
    y3 = header + left_h + caption + gap + (map_h - m3.height) // 2
    canvas.paste(m3, (gap + (W - 2 * gap - m3.width) // 2, y3))

    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out_path, quality=92)
    return out_path


def make_sequence_gif(paths, results, out_path: str | Path, max_side: int = 760) -> Path:
    frames = []
    with tempfile.TemporaryDirectory(prefix="vloc_viz_") as tmp:
        for i, (path, result) in enumerate(zip(paths, results)):
            frame_path = Path(tmp) / f"{i:04d}.jpg"
            draw_result_overlay(path, result, frame_path)
            im = Image.open(frame_path).convert("RGB")
            im.thumbnail((max_side, max_side), Image.LANCZOS)
            frames.append(im)
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if frames:
        frames[0].save(
            out_path, save_all=True, append_images=frames[1:],
            duration=250, loop=0, optimize=True, disposal=2,
        )
    return out_path


def make_contact_sheet(
    paths,
    results,
    out_path: str | Path,
    count: int = 6,
    tile: int = 600,
) -> Path:
    """A 3x2 grid of evenly spaced sequence overlays."""
    n = len(paths)
    if n == 0:
        raise ValueError("No frames for contact sheet")
    idxs = np.linspace(0, n - 1, min(count, n)).round().astype(int)
    cols = 3
    rows = int(np.ceil(len(idxs) / cols))
    gap, header = 20, 70
    W = cols * tile + (cols + 1) * gap
    H = rows * int(tile * 0.78) + (rows + 1) * gap + header
    canvas = Image.new("RGB", (W, H), (18, 20, 26))
    draw = ImageDraw.Draw(canvas)
    ok = sum(r.status == "ok" for r in results)
    tracked = sum(r.tracking for r in results)
    draw.text(
        (gap, 18),
        f"序列定位（{n} 帧，成功 {ok}，KLT 跟踪 {tracked} 帧）",
        font=_font(34), fill=(240, 245, 250),
    )
    tile_h = int(tile * 0.78)
    with tempfile.TemporaryDirectory(prefix="vloc_sheet_") as tmp:
        for k, i in enumerate(idxs):
            frame_path = Path(tmp) / f"{i:04d}.jpg"
            draw_result_overlay(paths[int(i)], results[int(i)], frame_path)
            im = Image.open(frame_path).convert("RGB")
            im.thumbnail((tile, tile_h), Image.LANCZOS)
            r, c = divmod(k, cols)
            x = gap + c * (tile + gap)
            y = header + gap + r * (tile_h + gap)
            canvas.paste(im, (x + (tile - im.width) // 2, y + (tile_h - im.height) // 2))
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out_path, quality=92)
    return out_path


def run_visualization(
    map_path: str | Path,
    image: str | Path | None = None,
    images: str | Path | None = None,
    output_dir: str | Path | None = None,
    cfg: Config | None = None,
    backend: str | None = None,
) -> dict:
    cfg = cfg or Config.load()
    map_path = Path(map_path)
    out_dir = Path(output_dir) if output_dir else map_path.parent / "viz"
    out_dir.mkdir(parents=True, exist_ok=True)

    pipeline = LocalizationPipeline(map_path, cfg, backend=backend)
    map_data = pipeline.map
    rec = _load_rec(map_path)

    query_path = Path(image) if image is not None else None
    artifacts: dict[str, str] = {}
    if images is not None:
        from .image_io import SUPPORTED_IMAGE_EXTS

        paths = sorted(
            p for p in Path(images).iterdir()
            if p.is_file() and p.suffix.lower() in SUPPORTED_IMAGE_EXTS
        )
        results = pipeline.localize_sequence(paths)
        gif = make_sequence_gif(paths, results, out_dir / "sequence.gif")
        artifacts["sequence_gif"] = str(gif)
        sheet = make_contact_sheet(paths, results, out_dir / "contact_sheet.png")
        artifacts["contact_sheet"] = str(sheet)
        ok_paths = [p for p, r in zip(paths, results) if r.status == "ok"]
        query_path = ok_paths[len(ok_paths) // 2] if ok_paths else paths[len(paths) // 2]

    if query_path is None:
        raise ValueError("Provide --image or --images")

    estimate, guidance, camera, _size = pipeline.relocalize_with_inliers(query_path)
    overlay = draw_overlay(
        query_path, out_dir / "query_overlay.png", guidance.as_dict(),
        inlier_keypoints=estimate.inlier_keypoints,
        status="ok", tracking=False,
        num_matches=estimate.num_matches, num_inliers=estimate.num_inliers,
        mean_reproj=estimate.mean_reproj_error,
        title=f"查询帧: {Path(query_path).name}",
    )
    map3d = plot_map_3d(map_data, out_dir / "map_3d.png", rec,
                        query_pose=estimate.pose, query_camera=camera)

    ref_bytes = map_data.ref_image
    if ref_bytes:
        ref_bgr = cv2.imdecode(np.frombuffer(ref_bytes, np.uint8), cv2.IMREAD_COLOR)
        ref_img = Image.fromarray(cv2.cvtColor(ref_bgr, cv2.COLOR_BGR2RGB))
    else:
        ref_img = Image.new("RGB", (640, 480), (30, 30, 30))
    summary = make_summary(
        map_data, ref_img, overlay, map3d, out_dir / "summary.png", guidance,
        title=f"视觉重定位  |  {map_data.num_unique_points} 个地图点  |  内点 {estimate.num_inliers}",
    )
    report = write_report_html(
        map_data,
        out_dir / "visualization.html",
        overlay,
        ref_img,
        estimate,
        guidance,
        rec=rec,
        query_pose=estimate.pose,
        query_camera=camera,
        map3d_path=map3d,
        title="视觉重定位可视化",
    )
    artifacts.update({
        "visualization_html": str(report) if report is not None else "",
        "query_overlay": str(overlay),
        "map_3d": str(map3d),
        "summary": str(summary),
    })
    (out_dir / "viz.json").write_text(json.dumps(artifacts, indent=2), encoding="utf-8")
    return artifacts


def _data_uri_from_pil(im: Image.Image, max_side: int = 1000, quality: int = 88) -> str:
    import base64
    import io

    im = im.convert("RGB")
    im.thumbnail((max_side, max_side), Image.LANCZOS)
    buf = io.BytesIO()
    im.save(buf, format="JPEG", quality=quality)
    return "data:image/jpeg;base64," + base64.b64encode(buf.getvalue()).decode("ascii")


def _data_uri_from_path(path: str | Path, max_side: int = 1000, quality: int = 88) -> str:
    return _data_uri_from_pil(_pil_rgb(path), max_side=max_side, quality=quality)


def write_report_html(
    map_data: MapData,
    out_path: str | Path,
    overlay_path: str | Path,
    reference_image: Image.Image,
    estimate,
    guidance: GuidanceResult,
    rec=None,
    query_pose: Pose | None = None,
    query_camera: Camera | None = None,
    map3d_path: str | Path | None = None,
    title: str = "视觉重定位可视化",
) -> Path | None:
    """One self-contained, colourful HTML: 3D map + query/reference images + metrics."""
    try:
        import plotly.graph_objects as go
    except Exception:  # noqa: BLE001
        logger.warning("plotly not available; skipping HTML report")
        return None

    pts = map_data.points
    colors_plot = map_data.colors
    if len(pts) > 25000:
        idx = np.random.default_rng(0).choice(len(pts), 25000, replace=False)
        pts = pts[idx]
        colors_plot = None if colors_plot is None else colors_plot[idx]
    depth = (pts @ map_data.ref_pose.R.T + map_data.ref_pose.t)[:, 2]
    d_lo, d_hi = np.percentile(depth, [2, 98])
    scale = max(map_data.ref_depth * 0.18, 1e-3)
    if colors_plot is not None:
        point_marker = {
            "size": 3.0,
            "color": [f"rgb({int(r)},{int(g)},{int(b)})" for r, g, b in colors_plot],
            "opacity": 0.95,
        }
        point_name = "地图点云（真实图像颜色）"
    else:
        point_marker = {
            "size": 2.2, "color": depth, "colorscale": "Turbo",
            "cmin": d_lo, "cmax": d_hi, "opacity": 0.85,
            "colorbar": {
                "title": {"text": "深度", "side": "right", "font": {"color": "#dfe8ff"}},
                "len": 0.62, "thickness": 14, "x": 0.01,
                "tickfont": {"color": "#dfe8ff"},
            },
        }
        point_name = "地图点云"

    traces = [
        go.Scatter3d(
            x=pts[:, 0], y=pts[:, 1], z=pts[:, 2], mode="markers",
            marker=point_marker, name=point_name, hoverinfo="skip",
        )
    ]

    def add_frustum(pose, camera, color, name, width=6):
        segs = _frustum_segments(pose, camera, scale)
        xs, ys, zs = [], [], []
        for p0, p1 in segs:
            xs += [p0[0], p1[0], None]
            ys += [p0[1], p1[1], None]
            zs += [p0[2], p1[2], None]
        traces.append(go.Scatter3d(
            x=xs, y=ys, z=zs, mode="lines",
            line={"color": color, "width": width},
            name=name, hoverinfo="skip",
        ))

    add_frustum(map_data.ref_pose, map_data.camera, "#ff3d71", "参考相机", 7)
    if query_pose is not None and query_camera is not None:
        add_frustum(query_pose, query_camera, "#2dff8f", "查询相机", 7)
        traces.append(go.Scatter3d(
            x=[query_pose.center[0]], y=[query_pose.center[1]], z=[query_pose.center[2]],
            mode="markers+text", text=["查询相机"], textposition="top center",
            textfont={"color": "#2dff8f", "size": 12},
            marker={"size": 7, "color": "#2dff8f", "symbol": "diamond"},
            name="查询相机中心",
        ))
    traces.append(go.Scatter3d(
        x=[map_data.ref_pose.center[0]], y=[map_data.ref_pose.center[1]],
        z=[map_data.ref_pose.center[2]],
        mode="markers+text", text=["参考相机"], textposition="top center",
        textfont={"color": "#ff7a9b", "size": 12},
        marker={"size": 7, "color": "#ff3d71", "symbol": "diamond"},
        name="参考相机中心",
    ))

    if rec is not None:
        ordered = sorted(
            (im for im in rec.images.values() if im.has_pose and im.name != "reference.jpg"),
            key=lambda im: im.name,
        )
        if len(ordered) > 1:
            centers = np.array([np.asarray(im.projection_center()) for im in ordered])
            traces.append(go.Scatter3d(
                x=centers[:, 0], y=centers[:, 1], z=centers[:, 2],
                mode="lines+markers",
                line={"color": "rgba(90,180,255,0.45)", "width": 3},
                marker={
                    "size": 4, "color": np.arange(len(centers)),
                    "colorscale": "Rainbow", "showscale": False,
                },
                name="建图相机轨迹",
                text=[im.name for im in ordered],
                hovertemplate="%{text}<extra></extra>",
            ))

    cam_bounds = [np.asarray(map_data.ref_pose.center)[None, :]]
    for p0, p1 in _frustum_segments(map_data.ref_pose, map_data.camera, scale):
        cam_bounds.append(np.asarray([p0, p1]))
    if query_pose is not None and query_camera is not None:
        cam_bounds.append(np.asarray(query_pose.center)[None, :])
        for p0, p1 in _frustum_segments(query_pose, query_camera, scale):
            cam_bounds.append(np.asarray([p0, p1]))
    if rec is not None:
        cam_centers = [
            np.asarray(im.projection_center()) for im in rec.images.values() if im.has_pose
        ]
        if cam_centers:
            cam_bounds.append(np.asarray(cam_centers))
    cam_xyz = np.concatenate(cam_bounds, axis=0)
    # Use percentiles for the (noisy) point cloud but exact extents for cameras,
    # so a few stray points cannot push the whole scene into a tiny corner.
    lo = np.minimum(np.percentile(pts, 1, axis=0), cam_xyz.min(axis=0))
    hi = np.maximum(np.percentile(pts, 99, axis=0), cam_xyz.max(axis=0))
    pad = (hi - lo) * 0.05 + 1e-3
    lo -= pad
    hi += pad
    axis_style = {
        "backgroundcolor": "rgba(18,22,40,0.45)",
        "gridcolor": "rgba(120,150,220,0.22)",
        "zerolinecolor": "rgba(120,150,220,0.35)",
        "color": "#dfe8ff",
    }
    fig = go.Figure(data=traces)
    fig.update_layout(
        paper_bgcolor="rgba(0,0,0,0)",
        plot_bgcolor="rgba(0,0,0,0)",
        font={"color": "#dfe8ff", "family": "Noto Sans CJK SC, sans-serif"},
        scene={
            "aspectmode": "data",
            "xaxis": {**axis_style, "title": "X", "range": [lo[0], hi[0]]},
            "yaxis": {**axis_style, "title": "Y", "range": [lo[1], hi[1]]},
            "zaxis": {**axis_style, "title": "Z", "range": [lo[2], hi[2]]},
            "camera": {
                "eye": {"x": 1.7, "y": -2.1, "z": 1.4},
                "up": {"x": 0, "y": 0, "z": 1},
            },
        },
        legend={
            "orientation": "h", "x": 0.0, "y": 0.99,
            "bgcolor": "rgba(15,18,32,0.55)", "bordercolor": "rgba(120,150,255,0.25)",
            "borderwidth": 1, "font": {"size": 11},
        },
        margin={"l": 0, "r": 0, "t": 8, "b": 0},
        autosize=True,
    )
    plot_div = fig.to_html(
        full_html=False, include_plotlyjs=True, div_id="map3d",
        config={"displaylogo": False, "responsive": True},
    )

    overlay_uri = _data_uri_from_path(overlay_path, max_side=1000, quality=88)
    ref_uri = _data_uri_from_pil(reference_image, max_side=900, quality=88)
    static_uri = (
        _data_uri_from_path(map3d_path, max_side=1200, quality=90)
        if map3d_path is not None else ""
    )
    tips = " / ".join(guidance.tips) if guidance.tips else "-"
    chips = [
        ("匹配 / 内点", f"{estimate.num_matches} / {estimate.num_inliers}", "#2dff8f"),
        ("重投影", f"{estimate.mean_reproj_error:.2f} px", "#7cc7ff"),
        ("距离", f"{guidance.dist:.3f}", "#ffd166"),
        ("光轴夹角", f"{guidance.angle_deg:.1f}°", "#ff9f43"),
        ("翻滚", f"{guidance.roll_deg:.1f}°", "#c792ff"),
        ("地图点", f"{map_data.num_unique_points}", "#5ce1e6"),
        ("条目", f"{len(map_data)}", "#8fa8ff"),
    ]
    chip_html = "".join(
        f'<div class="chip"><span>{k}</span><b style="color:{c}">{v}</b></div>'
        for k, v, c in chips
    )
    static_block = (
        '<div class="imgcap">静态 3D 预览（真实点云颜色 / 相机位姿）<br>'
        '<small>若上方交互式 3D 未显示，可直接看这张图</small></div>'
        f'<img src="{static_uri}" alt="static 3d map">'
        if static_uri else ""
    )

    html = f"""<!doctype html>
<html lang="zh">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
<style>
  :root {{ color-scheme: dark; }}
  * {{ box-sizing: border-box; }}
  body {{
    margin: 0; min-height: 100vh; color: #eaf0ff;
    font-family: "Noto Sans CJK SC", "Noto Sans SC", system-ui, sans-serif;
    background:
      radial-gradient(1200px 700px at 10% 0%, #1b2a63 0%, transparent 55%),
      radial-gradient(1000px 800px at 100% 10%, #5a1a52 0%, transparent 50%),
      radial-gradient(900px 700px at 50% 120%, #0b5a4a 0%, transparent 55%),
      #080b16;
  }}
  .wrap {{
    display: grid; grid-template-columns: minmax(0, 1fr) 430px;
    gap: 16px; padding: 16px; height: 100vh;
  }}
  .card {{
    background: rgba(14, 18, 34, 0.72);
    border: 1px solid rgba(120, 150, 255, 0.22);
    border-radius: 18px;
    box-shadow: 0 18px 60px rgba(0,0,0,0.45), inset 0 1px 0 rgba(255,255,255,0.06);
    backdrop-filter: blur(10px);
  }}
  #plot {{ min-width: 0; min-height: 0; overflow: hidden; }}
  #plot > div, #plot .plotly-graph-div {{ width: 100% !important; height: 100% !important; }}
  .side {{ padding: 18px; overflow: auto; }}
  h1 {{
    margin: 0 0 2px; font-size: 23px; letter-spacing: 0.5px;
    background: linear-gradient(90deg, #7cf7ff, #ff9ff3, #ffe066);
    -webkit-background-clip: text; background-clip: text; color: transparent;
  }}
  .sub {{ color: #93a4c8; font-size: 12px; margin-bottom: 14px; }}
  .chips {{ display: grid; grid-template-columns: 1fr 1fr; gap: 8px; margin-bottom: 14px; }}
  .chip {{
    background: rgba(255,255,255,0.045); border: 1px solid rgba(120,150,255,0.18);
    border-radius: 12px; padding: 8px 10px; display: flex; flex-direction: column; gap: 2px;
  }}
  .chip span {{ font-size: 11px; color: #93a4c8; }}
  .chip b {{ font-size: 15px; font-weight: 600; }}
  .tip {{
    border-radius: 14px; padding: 12px 14px; margin-bottom: 14px;
    background: linear-gradient(90deg, rgba(45,255,143,0.14), rgba(124,199,255,0.10));
    border: 1px solid rgba(45,255,143,0.35); font-size: 15px;
  }}
  .tip small {{ color: #93a4c8; display: block; font-size: 11px; margin-bottom: 3px; }}
  .imgcap {{ font-size: 12px; color: #9fb0d0; margin: 12px 2px 6px; }}
  img {{ width: 100%; border-radius: 12px; display: block;
         border: 1px solid rgba(120,150,255,0.18); }}
  .legend {{ display: flex; flex-wrap: wrap; gap: 10px; font-size: 12px; color: #b8c6e4; margin-top: 12px; }}
  .dot {{ width: 9px; height: 9px; border-radius: 50%; display: inline-block; margin-right: 5px; }}
  @media (max-width: 1100px) {{
    .wrap {{ grid-template-columns: 1fr; height: auto; }}
    #plot {{ height: 72vh; }}
  }}
</style>
</head>
<body>
  <div class="wrap">
    <div class="card" id="plot">{plot_div}</div>
    <div class="card side">
      <h1>{title}</h1>
      <div class="sub">VLOCMAP1 · XFeat · 点云取真实图像颜色 · 绿色为内点，橙色为参考框</div>
      <div class="chips">{chip_html}</div>
      <div class="tip"><small>下一步引导</small>{tips}</div>
      {static_block}
      <div class="imgcap">查询帧（叠加内点与参考框）</div>
      <img src="{overlay_uri}" alt="query overlay">
      <div class="imgcap">参考照片</div>
      <img src="{ref_uri}" alt="reference">
      <div class="legend">
        <span><i class="dot" style="background:#ff3d71"></i>参考相机</span>
        <span><i class="dot" style="background:#2dff8f"></i>查询相机</span>
        <span><i class="dot" style="background:#5ab4ff"></i>建图相机轨迹</span>
        <span><i class="dot" style="background:linear-gradient(90deg,#c33,#fff,#6a6)"></i>点云 = 真实图像颜色</span>
      </div>
    </div>
  </div>
</body>
</html>"""
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(html, encoding="utf-8")
    return out_path

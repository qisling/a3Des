#!/usr/bin/env python3
"""
a3Des · Estación de reconstrucción
==================================

Toma un paquete de escaneo sellado por la app a3Des (a3des_SCAN_*.zip) y:

  1. Verifica la integridad: cada archivo contra el manifiesto SHA-256.
  2. Arma un proyecto COLMAP usando las poses métricas de ARCore
     (el modelo queda a escala real, en metros, con el eje Y hacia arriba).
  3. Extrae y empareja puntos característicos y triangula la geometría
     con las poses conocidas; luego refina con ajuste de haces (pycolmap).
  4. Entrena el modelo fotorrealista (Gaussian splatting) con Brush,
     si está instalado, y deja el archivo listo para abrir en a3Des.
  5. Escribe un informe de reconstrucción con las huellas de entrada y salida.

Uso:
    python a3des_estacion.py a3des_SCAN_20261218_101500.zip
    python a3des_estacion.py paquete.zip --salida carpeta --pasos 15000
    python a3des_estacion.py paquete.zip --sin-entrenar   (solo geometría)

Requisitos:
    pip install pycolmap numpy pillow
    Brush (opcional, para el modelo fotorrealista): https://github.com/ArthurBrussee/brush/releases
"""
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time
import zipfile
from datetime import datetime
from pathlib import Path

import numpy as np

VERSION = "0.13.3"


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def log(msg: str):
    print(f"[{datetime.now():%H:%M:%S}] {msg}", flush=True)


# ---------------------------------------------------------------- geometría
def quat_to_rot(qx, qy, qz, qw):
    n = np.sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
    qx, qy, qz, qw = qx / n, qy / n, qz / n, qw / n
    return np.array([
        [1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw)],
        [2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw)],
        [2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy)],
    ])


def rot_to_quat_wxyz(R):
    t = np.trace(R)
    if t > 0:
        s = np.sqrt(t + 1.0) * 2
        w, x, y, z = 0.25 * s, (R[2, 1] - R[1, 2]) / s, (R[0, 2] - R[2, 0]) / s, (R[1, 0] - R[0, 1]) / s
    elif R[0, 0] > R[1, 1] and R[0, 0] > R[2, 2]:
        s = np.sqrt(1.0 + R[0, 0] - R[1, 1] - R[2, 2]) * 2
        w, x, y, z = (R[2, 1] - R[1, 2]) / s, 0.25 * s, (R[0, 1] + R[1, 0]) / s, (R[0, 2] + R[2, 0]) / s
    elif R[1, 1] > R[2, 2]:
        s = np.sqrt(1.0 + R[1, 1] - R[0, 0] - R[2, 2]) * 2
        w, x, y, z = (R[0, 2] - R[2, 0]) / s, (R[0, 1] + R[1, 0]) / s, 0.25 * s, (R[1, 2] + R[2, 1]) / s
    else:
        s = np.sqrt(1.0 + R[2, 2] - R[0, 0] - R[1, 1]) * 2
        w, x, y, z = (R[1, 0] - R[0, 1]) / s, (R[0, 2] + R[2, 0]) / s, (R[1, 2] + R[2, 1]) / s, 0.25 * s
    q = np.array([w, x, y, z])
    return q / np.linalg.norm(q) * (1 if q[0] >= 0 else -1)


# ARCore/OpenGL (X der., Y arriba, -Z adelante) -> COLMAP/OpenCV (X der., Y abajo, Z adelante)
GL_TO_CV = np.diag([1.0, -1.0, -1.0])


def arcore_to_colmap(fr):
    R_wc = quat_to_rot(fr["qx"], fr["qy"], fr["qz"], fr["qw"]) @ GL_TO_CV
    t_wc = np.array([fr["tx"], fr["ty"], fr["tz"]])
    R_cw = R_wc.T
    t_cw = -R_cw @ t_wc
    return R_cw, t_cw


# ---------------------------------------------------------------- pasos
def verificar(pkg: Path, work: Path) -> dict:
    log(f"Verificando paquete {pkg.name}")
    res = {"paquete": pkg.name, "sha256_paquete": sha256(pkg)}
    if not zipfile.is_zipfile(pkg):
        raise SystemExit(f"{pkg.name} no es un ZIP válido (¿descarga incompleta?).")
    raiz = work.resolve()
    with zipfile.ZipFile(pkg) as z:
        nombres = z.namelist()
        for n in nombres:
            p = (work / n).resolve()
            if p != raiz and raiz not in p.parents:
                raise SystemExit(f"Entrada sospechosa en el ZIP: {n}")
        z.extractall(work)
    mpath = work / "manifest.json"
    if not mpath.exists():
        raise SystemExit("El paquete no tiene manifest.json: no se puede verificar su integridad.")
    try:
        man = json.loads(mpath.read_text(encoding="utf-8"))
    except ValueError:
        raise SystemExit("manifest.json está dañado: no se puede verificar la integridad del paquete.")
    malos = [k for k, v in man.items() if not (work / k).is_file() or sha256(work / k) != v]
    # Todo archivo del paquete debe estar en el manifiesto (la app los declara todos):
    # uno no declarado indica que el paquete fue modificado después de sellarse.
    extra = sorted(n for n in nombres if not n.endswith("/") and n != "manifest.json" and n not in man)
    res["archivos"] = len(man)
    res["alterados"] = malos
    res["no_declarados"] = extra
    res["integro"] = not malos and not extra
    if malos:
        log(f"ALERTA: {len(malos)} archivo(s) no coinciden con el manifiesto: {malos[:5]}")
    if extra:
        log(f"ALERTA: {len(extra)} archivo(s) agregados que no están en el manifiesto: {extra[:5]}")
    if res["integro"]:
        log(f"Íntegro: {len(man)} archivos coinciden con sus huellas SHA-256.")
    return res


def verificar_firma_paquete(pkg: Path, clave: Path | None) -> dict:
    """Comprueba PAQUETE.zip.firma.json (exportado desde Registro › Exportar firma), si existe."""
    fpath = pkg.with_name(pkg.name + ".firma.json")
    if not fpath.exists():
        log("Sin archivo de firma (.firma.json) junto al paquete: solo se verifica el manifiesto.")
        return {"presente": False}
    try:
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        from verificar_firma import verificar_firma
    except SystemExit:
        log("No se pudo verificar la firma: instala 'cryptography'.")
        return {"presente": True, "verificada": False, "motivo": "falta cryptography"}
    doc = json.loads(fpath.read_text(encoding="utf-8"))
    r = verificar_firma(doc.get("firma", doc), pkg, clave)
    r.pop("ficha", None)
    log(("Firma digital VÁLIDA" if r["ok"] else "ALERTA: firma digital NO válida") + f" (clave {r['clave_calculada'][:16]}…)")
    return {"presente": True, **r}


def preparar_colmap(work: Path, proj: Path) -> dict:
    scan = json.loads((work / "scan.json").read_text())
    K = scan["intrinsics"]
    img_dir = proj / "images"
    sp0 = proj / "sparse" / "0"
    prior = proj / "prior"
    for d in (img_dir, sp0, prior):
        d.mkdir(parents=True, exist_ok=True)
    frames = scan["frames"]
    for fr in frames:
        shutil.copy(work / fr["file"], img_dir / Path(fr["file"]).name)
    (prior / "cameras.txt").write_text(
        f"1 PINHOLE {K['width']} {K['height']} {K['fx']} {K['fy']} {K['cx']} {K['cy']}\n")
    lines = []
    for i, fr in enumerate(frames, 1):
        R_cw, t = arcore_to_colmap(fr)
        q = rot_to_quat_wxyz(R_cw)
        lines.append(f"{i} {q[0]} {q[1]} {q[2]} {q[3]} {t[0]} {t[1]} {t[2]} 1 {Path(fr['file']).name}\n\n")
    (prior / "images.txt").write_text("".join(lines))
    (prior / "points3D.txt").write_text("")
    log(f"Proyecto COLMAP con {len(frames)} fotos y poses ARCore métricas.")
    return scan


def reconstruir(proj: Path, scan: dict, refinar: bool = True, externas: list | None = None, tag_m: float = 0.0, ajustar: bool = False) -> dict:
    import pycolmap
    db = proj / "database.db"
    if db.exists():
        db.unlink()
    img_dir = proj / "images"
    K = scan["intrinsics"]
    ro = pycolmap.ImageReaderOptions()
    ro.camera_model = "PINHOLE"
    ro.camera_params = f"{K['fx']},{K['fy']},{K['cx']},{K['cy']}"
    externas = externas or []
    nombres = [Path(fr["file"]).name for fr in scan["frames"]]
    log("Extrayendo puntos característicos (SIFT)…")
    pycolmap.extract_features(db, img_dir, image_names=nombres, camera_mode=pycolmap.CameraMode.SINGLE, reader_options=ro)
    if externas:
        log(f"Extrayendo puntos de {len(externas)} fotos de cámara externa (calibración desde EXIF, una cámara por carpeta)…")
        pycolmap.extract_features(db, img_dir, image_names=externas, camera_mode=pycolmap.CameraMode.PER_FOLDER)
    log("Emparejando fotos…")
    n = len(nombres) + len(externas)
    if n <= 400:
        pycolmap.match_exhaustive(db)
    else:
        pycolmap.match_sequential(db)
    dbo = pycolmap.Database.open(str(db))
    db_imgs = {im.name: im for im in dbo.read_all_images()}
    cams = {c.camera_id: c for c in dbo.read_all_cameras()}
    cam = cams[db_imgs[nombres[0]].camera_id]
    dbo.close()
    rec = pycolmap.Reconstruction()
    rec.add_camera_with_trivial_rig(cam)
    for fr in scan["frames"]:
        name = Path(fr["file"]).name
        R_cw, t = arcore_to_colmap(fr)
        pose = pycolmap.Rigid3d(pycolmap.Rotation3d(R_cw), t)
        im = pycolmap.Image(name=name, camera_id=cam.camera_id, image_id=db_imgs[name].image_id)
        rec.add_image_with_trivial_frame(im, pose)
    log("Triangulando la geometría con las poses conocidas de ARCore…")
    out = proj / "sparse" / "0"
    tri = pycolmap.triangulate_points(rec, db, img_dir, out)
    if refinar and tri.points3D:
        log("Refinando con ajuste de haces…")
        try:
            ref = centros_arcore(scan)
            pycolmap.bundle_adjustment(tri, pycolmap.BundleAdjustmentOptions())
            realinear(tri, ref)
            tri.write(str(out))
        except Exception as e:
            log(f"Ajuste de haces omitido: {e}")
    res_ext = None
    if externas:
        tri, res_ext = registrar_externas(proj, db, img_dir, out, tri, externas)
    res_tag = medir_apriltags(tri, img_dir, tag_m) if tag_m > 0 else None
    if res_tag and res_tag.get("factor") and ajustar:
        f = res_tag["factor"]
        tri.transform(pycolmap.Sim3d(f, pycolmap.Rotation3d(), np.zeros(3)))
        tri.write(str(out))
        res_tag["escala_ajustada"] = True
        log(f"Escala ajustada por los marcadores: × {f:.5f}")
    pts = np.array([p.xyz for p in tri.points3D.values()]) if tri.points3D else np.zeros((0, 3))
    err = float(np.mean([p.error for p in tri.points3D.values()])) if tri.points3D else None
    log(f"Geometría: {len(pts)} puntos 3D, error medio de reproyección {err:.2f} px" if err is not None else "Sin puntos 3D.")
    tri.export_PLY(str(proj / "puntos_colmap.ply"))
    if len(pts):
        cols = np.array([p.color for p in tri.points3D.values()], dtype=np.float32)
        escribir_splat_preliminar(proj / "a3des_preliminar.ply", pts, cols)
        exportar_e57(proj / "a3des_puntos.e57", pts, cols)
    return {"puntos3D": int(len(pts)), "error_reproyeccion_px": err, "fotos_externas": res_ext, "marcadores": res_tag,
            "extension_m": (pts.max(0) - pts.min(0)).round(3).tolist() if len(pts) else None,
            "minimo_m": pts.min(0).round(3).tolist() if len(pts) else None}


def centros_arcore(scan: dict) -> dict:
    """Centros de cámara medidos por ARCore (metros, Y arriba), por nombre de foto."""
    return {Path(fr["file"]).name: np.array([fr["tx"], fr["ty"], fr["tz"]], float) for fr in scan["frames"]}


def _centro(im) -> np.ndarray:
    T = im.cam_from_world() if callable(im.cam_from_world) else im.cam_from_world
    R = np.asarray(T.rotation.matrix()); t = np.asarray(T.translation)
    return -R.T @ t


def realinear(rec, ref: dict) -> dict | None:
    """Tras el ajuste de haces, devuelve el modelo al sistema métrico y vertical de ARCore con una
    similitud (Umeyama) entre los centros refinados y los medidos. Evita que el ajuste cambie la escala."""
    import pycolmap
    A, B = [], []
    for im in rec.images.values():
        if im.name in ref:
            A.append(_centro(im)); B.append(ref[im.name])
    if len(A) < 3:
        return None
    A = np.array(A); B = np.array(B)
    ma, mb = A.mean(0), B.mean(0); a, b = A - ma, B - mb
    U, S, Vt = np.linalg.svd(b.T @ a / len(A))
    D = np.eye(3); D[2, 2] = np.sign(np.linalg.det(U @ Vt))
    R = U @ D @ Vt
    s = float(np.trace(np.diag(S) @ D) / (a ** 2).sum(1).mean())
    t = mb - s * R @ ma
    rec.transform(pycolmap.Sim3d(s, pycolmap.Rotation3d(R), t))
    res = np.linalg.norm(np.array([_centro(im) for im in rec.images.values() if im.name in ref]) - B, axis=1)
    log(f"Modelo realineado con ARCore: escala × {s:.5f}, residuo de cámaras medio {res.mean()*100:.1f} cm (máx {res.max()*100:.1f} cm).")
    return {"escala": s, "residuo_medio_m": float(res.mean()), "residuo_max_m": float(res.max())}


def registrar_externas(proj: Path, db: Path, img_dir: Path, out: Path, tri, externas: list):
    """Registra fotos de una cámara externa en el modelo, sin mover las poses métricas de ARCore."""
    import pycolmap
    log("Registrando las fotos externas en el modelo (poses ARCore fijas)…")
    opts = pycolmap.IncrementalPipelineOptions()
    opts.fix_existing_frames = True
    if hasattr(opts, "multiple_models"):
        opts.multiple_models = False
    tmp = proj / "sparse_ext"
    tmp.mkdir(exist_ok=True)
    antes = {im.name: np.array(im.cam_from_world().translation if callable(im.cam_from_world) else im.cam_from_world.translation) for im in tri.images.values()}
    try:
        recs = pycolmap.incremental_mapping(db, img_dir, tmp, opts, input_path=out)
    except Exception as e:
        log(f"No se pudieron registrar las fotos externas: {e}")
        return tri, {"total": len(externas), "registradas": 0, "error": str(e)}
    if not recs:
        log("Ninguna foto externa se pudo registrar (poca superposición con el escaneo).")
        return tri, {"total": len(externas), "registradas": 0}
    rec = max(recs.values(), key=lambda r: r.num_reg_images() if hasattr(r, "num_reg_images") else len(r.images))
    ext_set = set(externas)
    reg = [im.name for im in rec.images.values() if im.name in ext_set and (im.has_pose if hasattr(im, "has_pose") else True)]
    mov = []
    for im in rec.images.values():
        if im.name in antes:
            t = np.array(im.cam_from_world().translation if callable(im.cam_from_world) else im.cam_from_world.translation)
            mov.append(float(np.linalg.norm(t - antes[im.name])))
    desp = max(mov) if mov else 0.0
    if reg and desp < 0.01:
        rec.write(str(out))
        log(f"Fotos externas registradas: {len(reg)} de {len(externas)}. Poses de ARCore intactas (desplazamiento máx. {desp*1000:.2f} mm).")
        res = {"total": len(externas), "registradas": len(reg), "no_registradas": sorted(ext_set - set(reg)),
               "desplazamiento_poses_arcore_mm": round(desp * 1000, 3)}
        return rec, res
    log(f"Se descartó el registro externo (registradas {len(reg)}, desplazamiento de ARCore {desp:.3f} m).")
    return tri, {"total": len(externas), "registradas": 0, "desplazamiento_poses_arcore_mm": round(desp * 1000, 3)}


def medir_apriltags(rec, img_dir: Path, lado_m: float) -> dict | None:
    """Detecta marcadores AprilTag 36h11, triangula sus esquinas y compara el lado con el impreso."""
    try:
        import cv2
    except ImportError:
        log("OpenCV no está instalado: se omite la verificación con marcadores.")
        return None
    dic = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
    prm = cv2.aruco.DetectorParameters()
    prm.cornerRefinementMethod = cv2.aruco.CORNER_REFINE_APRILTAG
    det = cv2.aruco.ArucoDetector(dic, prm)
    obs = {}
    for im in rec.images.values():
        g = cv2.imread(str(img_dir / im.name), cv2.IMREAD_GRAYSCALE)
        if g is None:
            continue
        corners, ids, _ = det.detectMarkers(g)
        if ids is None:
            continue
        cam = rec.cameras[im.camera_id]
        cfw = im.cam_from_world() if callable(im.cam_from_world) else im.cam_from_world
        P = np.asarray(cfw.matrix())
        for c, i in zip(corners, ids.flatten()):
            xy = np.asarray(cam.cam_from_img(c.reshape(4, 2).astype(np.float64)))
            obs.setdefault(int(i), []).append((P, xy))
    res = []
    for tid, L in sorted(obs.items()):
        if len(L) < 2:
            continue
        X = []
        for k in range(4):
            A = []
            for P, xy in L:
                x, y = xy[k]
                A.append(x * P[2] - P[0]); A.append(y * P[2] - P[1])
            _, _, Vt = np.linalg.svd(np.array(A))
            h = Vt[-1]; X.append(h[:3] / h[3])
        X = np.array(X)
        lados = [float(np.linalg.norm(X[k] - X[(k + 1) % 4])) for k in range(4)]
        med = float(np.mean(lados))
        res.append({"id": tid, "vistas": len(L), "lado_medido_m": round(med, 5), "lado_impreso_m": lado_m,
                    "error_pct": round((med - lado_m) / lado_m * 100, 2), "centro_m": X.mean(0).round(4).tolist()})
    if not res:
        log("No se encontraron marcadores AprilTag en al menos dos fotos.")
        return {"marcadores": [], "factor": None}
    f = float(np.median([lado_m / r["lado_medido_m"] for r in res]))
    for r in res:
        log(f"Marcador {r['id']}: lado {r['lado_medido_m']*100:.2f} cm (impreso {lado_m*100:.1f} cm, error {r['error_pct']:+.2f} %, {r['vistas']} vistas)")
    log(f"Verificación de escala con marcadores: factor × {f:.5f} ({(f-1)*100:+.2f} %).")
    return {"marcadores": res, "factor": round(f, 6), "error_escala_pct": round((1 / f - 1) * 100, 3)}


def exportar_e57(path: Path, xyz, rgb):
    """Nube de puntos en formato E57 (abre en FARO SCENE/Zone, Leica Cyclone, CloudCompare)."""
    try:
        import pye57
    except ImportError:
        log("pye57 no está instalado: se omite la exportación E57.")
        return
    try:
        e = pye57.E57(str(path), mode="w")
        c = np.clip(np.asarray(rgb), 0, 255).astype(np.uint8)
        e.write_scan_raw({"cartesianX": xyz[:, 0].astype(np.float64), "cartesianY": xyz[:, 1].astype(np.float64),
                          "cartesianZ": xyz[:, 2].astype(np.float64), "colorRed": c[:, 0], "colorGreen": c[:, 1], "colorBlue": c[:, 2]},
                         name="a3Des")
        e.close()
    except Exception as ex:
        log(f"No se pudo exportar E57: {ex}")


def escribir_splat_preliminar(path: Path, xyz, rgb, lado=0.012):
    """Vista previa en formato Gaussian splat a partir de los puntos coloreados (sin entrenamiento)."""
    n = len(xyz)
    C0 = 0.28209479177387814
    dc = (rgb / 255.0 - 0.5) / C0
    head = ("ply\nformat binary_little_endian 1.0\nelement vertex %d\n" % n +
            "".join(f"property float {k}\n" for k in
                    ["x", "y", "z", "nx", "ny", "nz", "f_dc_0", "f_dc_1", "f_dc_2", "opacity",
                     "scale_0", "scale_1", "scale_2", "rot_0", "rot_1", "rot_2", "rot_3"]) + "end_header\n")
    data = np.zeros((n, 17), dtype=np.float32)
    data[:, 0:3] = xyz
    data[:, 6:9] = dc
    data[:, 9] = 2.2
    data[:, 10:13] = np.log(lado)
    data[:, 13] = 1.0
    with open(path, "wb") as f:
        f.write(head.encode())
        f.write(data.tobytes())


def dataset_brush(proj: Path, destino: Path) -> Path:
    """Carpeta limpia para Brush: solo images/ y sparse/0 en formato texto.
    Brush elige el modelo COLMAP con más fotos (en empate, el primero por nombre) y usa como
    semilla el último .ply que encuentre; por eso no puede ver las carpetas auxiliares."""
    import pycolmap
    if destino.exists():
        shutil.rmtree(destino)
    sp = destino / "sparse" / "0"
    sp.mkdir(parents=True)
    pycolmap.Reconstruction(str(proj / "sparse" / "0")).write_text(str(sp))
    src = proj / "images"
    for f in src.rglob("*"):
        if f.is_file():
            d = destino / "images" / f.relative_to(src)
            d.parent.mkdir(parents=True, exist_ok=True)
            try:
                os.link(f, d)          # sin duplicar espacio en disco
            except OSError:
                shutil.copy2(f, d)
    return destino


def buscar_brush() -> str | None:
    aqui = Path(__file__).resolve().parent
    for n in ("brush.exe", "brush", "brush_app.exe", "brush_app"):
        if (aqui / n).exists():
            return str(aqui / n)
    return shutil.which("brush") or shutil.which("brush_app")


def entrenar(proj: Path, salida: Path, pasos: int) -> Path | None:
    brush = buscar_brush()
    if not brush:
        log("Brush no está instalado: se omite el modelo fotorrealista.")
        log("Ejecuta instalar_windows.bat (lo descarga solo) o deja brush.exe en la carpeta de la estación.")
        return None
    salida = Path(salida).resolve()
    ds = dataset_brush(Path(proj).resolve(), salida / "brush_datos")
    exp = salida / "brush_export"
    if exp.exists():
        shutil.rmtree(exp)
    destino = salida / "a3des_escena.ply"
    if destino.exists():
        destino.unlink()
    log(f"Entrenando el modelo fotorrealista con Brush ({pasos} pasos). Puede tardar entre 10 y 60 minutos según la tarjeta de video…")
    cmd = [brush, str(ds), "--total-train-iters", str(pasos), "--export-every", str(pasos),
           "--export-path", str(exp), "--export-name", "a3des_escena.ply"]
    t0 = time.time()
    try:
        r = subprocess.run(cmd)
    except OSError as e:
        log(f"No se pudo ejecutar Brush: {e}")
        return None
    res = exp / "a3des_escena.ply"
    if r.returncode != 0:
        log(f"Brush terminó con error (código {r.returncode}). No se entrega un modelo incompleto.")
        return None
    if not res.exists():
        log("Brush terminó pero no generó el archivo del modelo.")
        return None
    shutil.move(str(res), str(destino))
    shutil.rmtree(ds, ignore_errors=True)
    log(f"Modelo fotorrealista listo en {round((time.time()-t0)/60,1)} min: {destino.name}")
    return destino


EXT_OK = {".jpg", ".jpeg", ".png", ".tif", ".tiff"}


def copiar_externas(carpeta: Path, img_dir: Path):
    """Copia las fotos externas (con su huella SHA-256 y datos EXIF) a images/ext/<subcarpeta>/."""
    from PIL import Image
    from PIL.ExifTags import TAGS
    fotos = sorted(p for p in Path(carpeta).rglob("*") if p.suffix.lower() in EXT_OK)
    lista, nombres = [], []
    for p in fotos:
        rel = p.relative_to(carpeta)
        sub = rel.parent.as_posix() if rel.parent.as_posix() != "." else "camara"
        dest = img_dir / "ext" / sub / p.name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(p, dest)
        exif = {}
        try:
            raw = Image.open(p).getexif()
            for k, v in raw.items():
                n = TAGS.get(k, str(k))
                if n in ("Make", "Model", "DateTime", "LensModel"):
                    exif[n] = str(v).strip()
            sub_ifd = raw.get_ifd(0x8769) if hasattr(raw, "get_ifd") else {}
            for k, v in sub_ifd.items():
                n = TAGS.get(k, str(k))
                if n in ("DateTimeOriginal", "FocalLength", "FocalLengthIn35mmFilm", "LensModel"):
                    exif[n] = str(v).strip()
        except Exception:
            pass
        nombre = (Path("ext") / sub / p.name).as_posix()
        nombres.append(nombre)
        lista.append({"archivo": rel.as_posix(), "sha256": sha256(p), "exif": exif})
    log(f"Fotos externas: {len(fotos)} archivos con su huella SHA-256.")
    return nombres, {"carpeta": str(carpeta), "fotos": lista}


def main():
    ap = argparse.ArgumentParser(description="a3Des · Estación de reconstrucción 3D")
    ap.add_argument("paquete", type=Path, help="ZIP de escaneo generado por la app a3Des")
    ap.add_argument("--salida", type=Path, default=None)
    ap.add_argument("--pasos", type=int, default=15000, help="pasos de entrenamiento del splat")
    ap.add_argument("--sin-entrenar", action="store_true")
    ap.add_argument("--fotos", type=Path, default=None, help="carpeta con fotos de una cámara externa (réflex/mirrorless) para complementar el escaneo")
    ap.add_argument("--marcador-cm", type=float, default=10.0, help="lado impreso del marcador AprilTag en cm (0 = no buscar)")
    ap.add_argument("--ajustar-escala", action="store_true", help="aplicar el factor de escala medido con los marcadores")
    ap.add_argument("--clave", type=Path, default=None, help="clave pública del teléfono (.pem/.json) para comprobar la firma")
    a = ap.parse_args()
    t0 = time.time()
    salida = a.salida or a.paquete.with_suffix("")
    salida = salida.parent / (salida.name + "_reconstruccion")
    work, proj = salida / "paquete", salida / "colmap"
    salida.mkdir(parents=True, exist_ok=True)
    informe = {"estacion": f"a3Des {VERSION}", "inicio": datetime.now().astimezone().isoformat(timespec="seconds")}
    informe["verificacion"] = verificar(a.paquete, work)
    informe["firma"] = verificar_firma_paquete(a.paquete, a.clave)
    if not informe["verificacion"]["integro"]:
        log("Se continúa, pero el informe dejará constancia de la alteración.")
    scan = preparar_colmap(work, proj)
    informe["escaneo"] = {"creado": scan.get("created"), "equipo": scan.get("device"), "fotos": len(scan["frames"]),
                          "contexto": scan.get("extra", {}), "calidad": scan.get("quality")}
    if scan.get("quality"):
        q = scan["quality"]; rj = q.get("rejected", {})
        log(f"Control de calidad del teléfono: {q.get('accepted')} fotos aceptadas, "
            f"{sum(int(v or 0) for v in rj.values())} descartadas, cobertura {q.get('coverage', {}).get('percent', '?')} %.")
    shutil.copy(work / "points_arcore.ply", proj / "points_arcore.ply") if (work / "points_arcore.ply").exists() else None
    externas = []
    if a.fotos:
        externas, informe["fotos_externas"] = copiar_externas(a.fotos, proj / "images")
    informe["geometria"] = reconstruir(proj, scan, externas=externas, tag_m=a.marcador_cm / 100.0, ajustar=a.ajustar_escala)
    shutil.copy(proj / "puntos_colmap.ply", salida / "a3des_puntos.ply")
    if (proj / "a3des_preliminar.ply").exists():
        shutil.copy(proj / "a3des_preliminar.ply", salida / "a3des_preliminar.ply")
    modelo = None if a.sin_entrenar else entrenar(proj, salida, a.pasos)
    if (proj / "a3des_puntos.e57").exists():
        shutil.copy(proj / "a3des_puntos.e57", salida / "a3des_puntos.e57")
    salidas = {p.name: sha256(p) for p in [salida / "a3des_puntos.ply", salida / "a3des_puntos.e57", salida / "a3des_preliminar.ply", modelo] if p and p.exists()}
    informe["salidas"] = salidas
    informe["duracion_s"] = round(time.time() - t0, 1)
    informe["fin"] = datetime.now().astimezone().isoformat(timespec="seconds")
    (salida / "informe_reconstruccion.json").write_text(json.dumps(informe, indent=1, ensure_ascii=False))
    log("Listo.")
    for k, v in salidas.items():
        log(f"  {k}  SHA-256 {v}")
    log(f"Abre {'a3des_escena.ply' if modelo else 'a3des_preliminar.ply'} en a3Des › Escena 3D › Abrir escaneo.")


if __name__ == "__main__":
    main()

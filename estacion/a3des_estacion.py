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
import shutil
import subprocess
import sys
import time
import zipfile
from datetime import datetime
from pathlib import Path

import numpy as np

VERSION = "0.11"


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


def reconstruir(proj: Path, scan: dict, refinar: bool = True) -> dict:
    import pycolmap
    db = proj / "database.db"
    if db.exists():
        db.unlink()
    img_dir = proj / "images"
    K = scan["intrinsics"]
    ro = pycolmap.ImageReaderOptions()
    ro.camera_model = "PINHOLE"
    ro.camera_params = f"{K['fx']},{K['fy']},{K['cx']},{K['cy']}"
    log("Extrayendo puntos característicos (SIFT)…")
    pycolmap.extract_features(db, img_dir, camera_mode=pycolmap.CameraMode.SINGLE, reader_options=ro)
    log("Emparejando fotos…")
    n = len(scan["frames"])
    if n <= 150:
        pycolmap.match_exhaustive(db)
    else:
        pycolmap.match_sequential(db)
    dbo = pycolmap.Database.open(str(db))
    db_imgs = {im.name: im for im in dbo.read_all_images()}
    cam = dbo.read_all_cameras()[0]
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
            pycolmap.bundle_adjustment(tri, pycolmap.BundleAdjustmentOptions())
            tri.write(str(out))
        except Exception as e:
            log(f"Ajuste de haces omitido: {e}")
    pts = np.array([p.xyz for p in tri.points3D.values()]) if tri.points3D else np.zeros((0, 3))
    err = float(np.mean([p.error for p in tri.points3D.values()])) if tri.points3D else None
    log(f"Geometría: {len(pts)} puntos 3D, error medio de reproyección {err:.2f} px" if err is not None else "Sin puntos 3D.")
    tri.export_PLY(str(proj / "puntos_colmap.ply"))
    if len(pts):
        cols = np.array([p.color for p in tri.points3D.values()], dtype=np.float32)
        escribir_splat_preliminar(proj / "a3des_preliminar.ply", pts, cols)
    return {"puntos3D": int(len(pts)), "error_reproyeccion_px": err,
            "extension_m": (pts.max(0) - pts.min(0)).round(3).tolist() if len(pts) else None,
            "minimo_m": pts.min(0).round(3).tolist() if len(pts) else None}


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


def entrenar(proj: Path, salida: Path, pasos: int) -> Path | None:
    brush = shutil.which("brush") or shutil.which("brush_app") or shutil.which("brush.exe")
    if not brush:
        log("Brush no está instalado: se omite el modelo fotorrealista.")
        log("Descárgalo de https://github.com/ArthurBrussee/brush/releases y vuelve a ejecutar,")
        log(f"o abre la carpeta {proj} directamente en la app Brush.")
        return None
    destino = salida / "a3des_escena.ply"
    log(f"Entrenando Gaussian splatting con Brush ({pasos} pasos)…")
    cmd = [brush, str(proj), "--total-train-iters", str(pasos), "--export-every", str(pasos),
           "--export-path", str(salida), "--export-name", "a3des_escena.ply"]
    r = subprocess.run(cmd)
    if r.returncode != 0 or not destino.exists():
        cands = sorted(salida.glob("*.ply"), key=lambda p: p.stat().st_mtime)
        if cands:
            cands[-1].rename(destino)
    return destino if destino.exists() else None


def main():
    ap = argparse.ArgumentParser(description="a3Des · Estación de reconstrucción 3D")
    ap.add_argument("paquete", type=Path, help="ZIP de escaneo generado por la app a3Des")
    ap.add_argument("--salida", type=Path, default=None)
    ap.add_argument("--pasos", type=int, default=15000, help="pasos de entrenamiento del splat")
    ap.add_argument("--sin-entrenar", action="store_true")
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
    informe["geometria"] = reconstruir(proj, scan)
    shutil.copy(proj / "puntos_colmap.ply", salida / "a3des_puntos.ply")
    if (proj / "a3des_preliminar.ply").exists():
        shutil.copy(proj / "a3des_preliminar.ply", salida / "a3des_preliminar.ply")
    modelo = None if a.sin_entrenar else entrenar(proj, salida, a.pasos)
    salidas = {p.name: sha256(p) for p in [salida / "a3des_puntos.ply", salida / "a3des_preliminar.ply", modelo] if p and p.exists()}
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

"""Pruebas automáticas de la estación a3Des con un escaneo sintético (sin datos reales).

Uso:  python pruebas/prueba_estacion.py      (desde la raíz del repositorio)
Comprueba: conversión de poses ARCore → COLMAP (proyección exacta), verificación del
paquete (íntegro, archivo alterado, archivo agregado, ruta maliciosa, ZIP dañado),
preparación del proyecto COLMAP, splat preliminar, firma ECDSA (si está `cryptography`)
y la huella encadenada de la bitácora (mismo algoritmo que la app).
"""
import base64
import hashlib
import json
import sys
import tempfile
import zipfile
from pathlib import Path

import numpy as np

AQUI = Path(__file__).resolve().parent
sys.path.insert(0, str(AQUI.parent / "estacion"))
import a3des_estacion as E  # noqa: E402

E.log = lambda m: None
fallas = 0
total = 0


def ok(c, msg):
    global fallas, total
    total += 1
    print(("  ✓ " if c else "  ✗ ") + msg)
    if not c:
        fallas += 1


def debe_fallar(fn, msg):
    try:
        fn()
        ok(False, msg)
    except SystemExit:
        ok(True, msg)


rng = np.random.default_rng(7)

# ------------------------------------------------------------ escaneo sintético
K = dict(width=640, height=480, fx=500.0, fy=500.0, cx=320.0, cy=240.0)
punto = np.array([0.3, 0.9, -0.2])  # punto de la escena, en metros (mundo ARCore)


def mirar(pos, objetivo):
    """Pose ARCore (cámara GL: -Z adelante, +Y arriba) que mira hacia el objetivo."""
    f = objetivo - pos
    f /= np.linalg.norm(f)
    r = np.cross(f, [0, 1, 0])
    r /= np.linalg.norm(r)
    u = np.cross(r, f)
    R = np.stack([r, u, -f], axis=1)
    w, x, y, z = E.rot_to_quat_wxyz(R)
    return dict(qx=x, qy=y, qz=z, qw=w, tx=pos[0], ty=pos[1], tz=pos[2])


frames = []
for k in range(8):
    a = 2 * np.pi * k / 8
    pos = punto + np.array([1.5 * np.cos(a), 0.4 + 0.1 * k, 1.5 * np.sin(a)])
    frames.append({"file": f"frames/f{k:03d}.jpg", **mirar(pos, punto), "q": {"sharp": 500 + k}})

print("Geometría:")
qs = rng.normal(size=(50, 4))
err = 0
for q in qs:
    R = E.quat_to_rot(*q)
    w, x, y, z = E.rot_to_quat_wxyz(R)
    err = max(err, np.abs(E.quat_to_rot(x, y, z, w) - R).max())
    err = max(err, abs(np.linalg.det(R) - 1))
ok(err < 1e-9, f"cuaternión ↔ rotación consistente (error máx. {err:.1e})")
px = []
for fr in frames:
    R_cw, t = E.arcore_to_colmap(fr)
    pc = R_cw @ punto + t
    px.append((K["fx"] * pc[0] / pc[2] + K["cx"], K["fy"] * pc[1] / pc[2] + K["cy"], pc[2]))
px = np.array(px)
ok(np.all(px[:, 2] > 0) and np.abs(px[:, :2] - [K["cx"], K["cy"]]).max() < 1e-6,
   "el punto observado se proyecta al centro de cada foto (convención COLMAP correcta)")
ok(abs(px[0, 2] - np.linalg.norm(np.array([frames[0]["tx"], frames[0]["ty"], frames[0]["tz"]]) - punto)) < 1e-9,
   "la profundidad conserva la escala métrica")


def paquete(dirz: Path, alterar=None, agregar=None, ruta_mala=False, sin_manifiesto=False) -> Path:
    files = {"scan.json": json.dumps({"version": 2, "intrinsics": K, "frames": frames}).encode()}
    for fr in frames:
        files[fr["file"]] = bytes(rng.integers(0, 256, 2048, dtype=np.uint8))
    man = {k: hashlib.sha256(v).hexdigest() for k, v in files.items()}
    if alterar:
        files[alterar] = files[alterar][:-1] + b"x"
    if agregar:
        files[agregar] = b"agregado"
    if ruta_mala:
        files["../fuera.txt"] = b"x"
    p = dirz / "escaneo.zip"
    with zipfile.ZipFile(p, "w") as z:
        for k, v in files.items():
            z.writestr(k, v)
        if not sin_manifiesto:
            z.writestr("manifest.json", json.dumps(man, indent=1))
    return p


print("Verificación del paquete:")
with tempfile.TemporaryDirectory() as td:
    td = Path(td)

    def caso(nombre, **kw):
        d = td / nombre
        (d / "w").mkdir(parents=True)
        return paquete(d, **kw), d / "w"

    p, w = caso("bueno")
    r = E.verificar(p, w)
    ok(r["integro"] and r["archivos"] == 9 and r["sha256_paquete"] == E.sha256(p), "paquete íntegro (9 archivos)")
    proj = td / "bueno" / "proj"
    scan = E.preparar_colmap(w, proj)
    imgs = (proj / "prior" / "images.txt").read_text().strip().split("\n\n")
    ok(len(scan["frames"]) == 8 and len(imgs) == 8 and len(list((proj / "images").iterdir())) == 8,
       "proyecto COLMAP con 8 fotos y poses")
    cam = (proj / "prior" / "cameras.txt").read_text().split()
    ok(cam[1] == "PINHOLE" and float(cam[4]) == 500.0, "cámara PINHOLE con intrínsecos ARCore")

    p, w = caso("alterado", alterar="frames/f003.jpg")
    r = E.verificar(p, w)
    ok(not r["integro"] and r["alterados"] == ["frames/f003.jpg"], "detecta una foto alterada")
    p, w = caso("agregado", agregar="frames/f999.jpg")
    r = E.verificar(p, w)
    ok(not r["integro"] and r["no_declarados"] == ["frames/f999.jpg"], "detecta una foto agregada fuera del manifiesto")
    p, w = caso("ruta", ruta_mala=True)
    debe_fallar(lambda: E.verificar(p, w), "rechaza rutas que salen de la carpeta (../)")
    p, w = caso("sinman", sin_manifiesto=True)
    debe_fallar(lambda: E.verificar(p, w), "rechaza un paquete sin manifest.json con mensaje claro")
    roto = td / "roto.zip"
    roto.write_bytes(b"PK\x03\x04 incompleto")
    (td / "rw").mkdir()
    debe_fallar(lambda: E.verificar(roto, td / "rw"), "rechaza un ZIP dañado con mensaje claro")

    print("Splat preliminar:")
    xyz = rng.normal(size=(100, 3)).astype(np.float32)
    rgb = rng.integers(0, 256, (100, 3)).astype(np.float32)
    sp = td / "s.ply"
    E.escribir_splat_preliminar(sp, xyz, rgb)
    b = sp.read_bytes()
    cab = b[: b.index(b"end_header\n") + 11]
    datos = np.frombuffer(b[len(cab):], dtype=np.float32).reshape(-1, 17)
    ok(b"element vertex 100" in cab and datos.shape == (100, 17) and np.allclose(datos[:, :3], xyz),
       "PLY de Gaussian splat con 100 puntos y 17 propiedades")

    print("Firma digital:")
    try:
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec
        import verificar_firma as VF
        priv = ec.generate_private_key(ec.SECP256R1())
        der = priv.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
        archivo = td / "IMG_1.jpg"
        archivo.write_bytes(b"foto sintetica")
        # texto como lo produce org.json de Android (barras escapadas)
        msg = '{"name":"IMG_1.jpg","sha256":"%s","caseId":"c1","plano":"Detalle con testigo métrico","ruta":"a\\/b"}' % E.sha256(archivo)
        firma = {"esquema": "a3des-firma-v1", "alg": "ECDSA-P256-SHA256", "clave": hashlib.sha256(der).hexdigest(),
                 "pub": base64.b64encode(der).decode(), "msg": msg,
                 "sig": base64.b64encode(priv.sign(msg.encode(), ec.ECDSA(hashes.SHA256()))).decode()}
        ok(VF.verificar_firma(firma, archivo)["ok"], "firma válida")
        archivo.write_bytes(b"foto alterada")
        ok(not VF.verificar_firma(firma, archivo)["ok"], "archivo alterado → firma no válida")
        ok(not VF.verificar_firma({**firma, "msg": msg.replace("c1", "c2")})["ok"], "ficha alterada → firma no válida")
    except ImportError:
        print("  · omitido: falta el módulo cryptography")

print("Bitácora:")
cadena = [
    (0, "2026-12-18T03:10:00-03:00", "c1", "Caso creado", "Apertura del registro digital en a3Des 0.9"),
    (1, "2026-12-18T03:11:05-03:00", "c1", "Datos del caso",
     'Título: «Homicidio "La Pintana"» → «Ñuñoa\\\\sitio»\nlínea\ttab\u0001\u000b 📷'),
    (2, "2026-12-18T03:12:00-03:00", "c1", "Captura", "IMG_1.jpg sha256 abc"),
]
esperado = ["94047536e1c737f9e1c7aa7655cacc760b12895cad201f9ce9f00bf801c3b947",
            "2b9bd551f116b85586867498f1634b208f227b88511213e85da3b6b8120124d1",
            "db26f7b4f4d1edb806bfff5a7971161230f58ebf123336dd183021aca53c9534"]
prev, hs = "0" * 64, []
for e in cadena:
    t = json.dumps([*e, prev], ensure_ascii=False, separators=(",", ":"))
    prev = hashlib.sha256(t.encode()).hexdigest()
    hs.append(prev)
ok(hs == esperado, "huella encadenada idéntica a la de la app (mismos vectores que IntegrityTest.kt)")

print(f"\n{total - fallas}/{total} comprobaciones correctas.")
sys.exit(1 if fallas else 0)

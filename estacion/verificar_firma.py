#!/usr/bin/env python3
"""Verificador independiente de firmas a3Des (esquema a3Des-firma-v1).

Comprueba, sin la app, que un archivo de evidencia (foto, video o paquete de escaneo)
es el mismo que el teléfono registró y firmó:

  1. la firma ECDSA P-256 / SHA-256 es válida sobre el texto exacto de la ficha (firma.msg);
  2. la huella SHA-256 que figura en la ficha firmada es la del archivo;
  3. (opcional) la clave que firmó es la clave pública del equipo entregada por separado.

Uso:
  python verificar_firma.py ARCHIVO [ARCHIVO.firma.json] [--clave a3des_clave_publica_XXXX.pem]

Código de salida: 0 si todo es válido, 1 si algo falla, 2 si faltan datos.
Requiere el paquete "cryptography" (pip install cryptography).
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import json
import sys
from pathlib import Path

try:
    from cryptography.exceptions import InvalidSignature
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
except ImportError:  # pragma: no cover
    print("Falta el paquete 'cryptography': pip install cryptography")
    sys.exit(2)


def sha256_file(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def key_id(pub) -> str:
    der = pub.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    return hashlib.sha256(der).hexdigest()


def cargar_clave(path: Path):
    data = path.read_bytes()
    if path.suffix.lower() == ".json":
        data = json.loads(data)["pem"].encode()
    return serialization.load_pem_public_key(data)


def verificar_firma(firma: dict, archivo: Path | None = None, clave_pem: Path | None = None) -> dict:
    """Devuelve un dict con 'ok' y el detalle de cada comprobación."""
    r = {"esquema": firma.get("esquema"), "clave": firma.get("clave"), "firmadoEn": firma.get("firmadoEn")}
    if firma.get("alg") != "ECDSA-P256-SHA256":
        return {**r, "ok": False, "motivo": f"algoritmo no soportado: {firma.get('alg')}"}
    pub = serialization.load_der_public_key(base64.b64decode(firma["pub"]))
    r["clave_calculada"] = key_id(pub)
    r["clave_coincide_id"] = r["clave_calculada"] == firma.get("clave")
    msg = firma["msg"].encode("utf-8")
    try:
        pub.verify(base64.b64decode(firma["sig"]), msg, ec.ECDSA(hashes.SHA256()))
        r["firma_valida"] = True
    except InvalidSignature:
        r["firma_valida"] = False
    ficha = json.loads(firma["msg"])
    r["ficha"] = {k: ficha.get(k) for k in ("name", "sha256", "time", "device", "lat", "lon", "plano", "evidencia", "caseId") if k in ficha}
    if archivo is not None:
        r["sha256_archivo"] = sha256_file(archivo)
        r["huella_coincide"] = r["sha256_archivo"] == ficha.get("sha256")
    if clave_pem is not None:
        r["clave_esperada"] = key_id(cargar_clave(clave_pem))
        r["clave_es_la_esperada"] = r["clave_esperada"] == r["clave_calculada"]
    checks = [r["firma_valida"], r["clave_coincide_id"], r.get("huella_coincide", True), r.get("clave_es_la_esperada", True)]
    r["ok"] = all(checks)
    return r


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Verifica la firma digital a3Des de un archivo de evidencia.")
    ap.add_argument("archivo", type=Path)
    ap.add_argument("firma", type=Path, nargs="?", help="ARCHIVO.firma.json (por defecto, junto al archivo)")
    ap.add_argument("--clave", type=Path, help="clave pública del equipo (.pem o .json exportado desde a3Des)")
    ap.add_argument("--json", action="store_true", help="imprime el resultado en JSON")
    a = ap.parse_args(argv)
    fpath = a.firma or a.archivo.with_name(a.archivo.name + ".firma.json")
    if not a.archivo.exists() or not fpath.exists():
        print(f"No se encontró {a.archivo if not a.archivo.exists() else fpath}")
        return 2
    doc = json.loads(fpath.read_text(encoding="utf-8"))
    r = verificar_firma(doc.get("firma", doc), a.archivo, a.clave)
    if a.json:
        print(json.dumps(r, ensure_ascii=False, indent=2))
    else:
        si = lambda b: "SÍ" if b else "NO"
        print(f"Archivo:            {a.archivo.name}")
        print(f"Firma ECDSA válida: {si(r['firma_valida'])}")
        print(f"Huella coincide:    {si(r['huella_coincide'])}  ({r['sha256_archivo']})")
        print(f"ID de clave:        {r['clave_calculada']}" + ("" if r["clave_coincide_id"] else "  (NO coincide con el declarado)"))
        if "clave_es_la_esperada" in r:
            print(f"Clave del equipo:   {si(r['clave_es_la_esperada'])} es la clave pública entregada")
        else:
            print("Clave del equipo:   no comprobada (usa --clave con la clave pública exportada del teléfono)")
        f = r["ficha"]
        print(f"Capturado:          {f.get('time')} · {f.get('device')}" + (f" · GPS {f.get('lat')}, {f.get('lon')}" if f.get("lat") is not None else ""))
        print("RESULTADO:          " + ("VÁLIDO" if r["ok"] else "NO VÁLIDO"))
    return 0 if r["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())

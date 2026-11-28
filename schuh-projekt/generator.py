"""
Layerwerk FLUX – parametrischer, voll druckbarer Slip-on-Schuh (ein Teil, Sohle unten).

Aufbau (von unten nach oben):
  Laufsohle   massiv, Dreieck-/Sechseck-Profil, 3 Biegerillen im Vorfuß, Gummirand rundum
  Zwischen-   Gyroid-Gitter (an den Seiten offen sichtbar) = Dämpfung; Ferse größere Zellen
  sohle
  Fußbett     Platte mit Fersenschale, Längsgewölbe-Stütze und Randwulst
  Oberschuh   Schale um einen Fuß-Leisten; Voronoi-Perforation mit weich auslaufenden Kanten,
              geschwungenes geschlossenes Seitenband (Fersen- & Zehenkappe),
              gepolsterter runder Einstiegsrand, Fersenlasche mit Griffloch

Methode: alle Bauteile als kontinuierliche Abstandsfelder (mm, negativ = Material), verbunden mit
weichen Übergängen (smooth-min) -> Marching Cubes (0,5 mm) -> wasserdichtes STL.

Aufruf:  python3 generator.py 45      (oder 30, oder jede andere EU-Größe)
"""
import sys, json, time
import numpy as np
from scipy import ndimage as ndi
from scipy.interpolate import PchipInterpolator
from scipy.spatial import cKDTree
from skimage import measure
from matplotlib.path import Path
import trimesh

T0 = time.time()
def log(*a):
    print(f'[{time.time() - T0:6.1f}s]', *a, flush=True)

F = np.float32
from functools import reduce
def MX(l): return reduce(np.maximum, l)
def MN(l): return reduce(np.minimum, l)


def parameter(eu):
    """Alle Maße aus der EU-Größe (Pariser Stich: 1 Größe = 6,67 mm Leistenlänge)."""
    kind = eu < 36
    L = eu * 20.0 / 3.0 + (0 if kind else 3)  # Leistenlänge (EU 30 = 200, EU 45 = 303 mm) -> ~10 / 15 mm Zehenspiel
    s = L / 300.0
    return dict(
        eu=eu, L=L, kind=kind, s=s,
        breite=L * (0.395 if kind else 0.372),   # Leisten-Ballenbreite: 79 mm (EU 30) / 113 mm (EU 45) -> innen ~76 / ~110 mm
        h=0.5,                                   # Voxelgröße
        wand=1.9 if kind else 2.2,               # Oberschuh
        flare=2.5 if kind else 3.5,              # Sohle steht seitlich über
        sohle_ferse=18.0 if kind else 24.0,      # bis Fußbett
        sohle_ballen=12.0 if kind else 15.0,     # -> Sprengung 6 / 9 mm
        laufsohle=2.4 if kind else 2.8,
        fussbett=2.2 if kind else 2.5,
        rand_h=4.5 if kind else 6.5,
        gyroid_zelle=(7.0, 8.5) if kind else (9.0, 11.0),   # Vorfuß / Ferse
        gyroid_wand=0.9 if kind else 1.1,        # Recherche: 90A -> 0,9–1,1 mm
        loch_abstand=7.5 if kind else 10.5,
        steg=2.1 if kind else 2.5,
        bogen=9.0 * s,
        fersenschale=5.0 * s,
        einstieg_ferse=46.0 * s + (8 if kind else 10),   # Kragenhöhe über Fußbett an der Ferse
        einstieg_seite=36.0 * s + 6,
    )


def grundriss(P):
    """Fußumriss (rechter Fuß, x = Ferse->Zehe, +y = innen/medial) als Polygon in mm."""
    L, B = P['L'], P['breite'] / 2
    t  = np.array([0.00, 0.04, 0.10, 0.20, 0.32, 0.45, 0.58, 0.68, 0.74, 0.82, 0.90, 0.96, 1.00])
    me = np.array([0.00, 0.52, 0.66, 0.68, 0.62, 0.60, 0.84, 0.98, 1.00, 0.97, 0.84, 0.58, 0.00])
    la = np.array([0.00, 0.54, 0.70, 0.74, 0.80, 0.87, 0.96, 1.00, 0.98, 0.88, 0.66, 0.38, 0.00])
    tt = np.linspace(0, 1, 500)
    fm, fl = PchipInterpolator(t, me)(tt), PchipInterpolator(t, la)(tt)
    # elliptische Kappen: runde Ferse, weich gerundete Zehe
    kf = np.clip(tt / 0.13, 0, 1); kz = np.clip((1 - tt) / 0.17, 0, 1)
    rund = np.sqrt(1 - (1 - kf) ** 2) * np.sqrt(1 - (1 - kz) ** 2)
    me2 = PchipInterpolator(t, np.maximum(me, [0.62, 0.62, 0.66, 0.68, 0.62, 0.60, 0.84, 0.98, 1.00, 0.97, 0.88, 0.80, 0.70]))(tt)
    la2 = PchipInterpolator(t, np.maximum(la, [0.66, 0.66, 0.70, 0.74, 0.80, 0.87, 0.96, 1.00, 0.98, 0.88, 0.74, 0.60, 0.50]))(tt)
    fm, fl = me2 * rund, la2 * rund
    versatz = PchipInterpolator([0, 0.6, 0.85, 1.0], [0, 0, 0.08, 0.16])(tt) * B
    x = tt * L
    return np.vstack([np.c_[x, versatz + fm * B], np.c_[x[::-1], (versatz - fl * B)[::-1]]])


def glatt(a, b, v):
    u = np.clip((v - a) / (b - a), 0, 1); return u * u * (3 - 2 * u)

def smin(a, b, k):
    """weiche Vereinigung (Rundung k mm)"""
    hh = np.maximum(k - np.abs(a - b), 0) / k
    return np.minimum(a, b) - hh * hh * k * 0.25

def smax(a, b, k):
    return -smin(-a, -b, k)


def baue(eu):
    P = parameter(eu)
    L, h = P['L'], P['h']
    log(f'EU {eu:g}: Innenlänge {L:.0f} mm, Ballenbreite {P["breite"]:.0f} mm')
    umriss = grundriss(P)

    rand = P['wand'] + P['flare'] + 6
    x0, x1 = -rand - 8, L + rand
    y0, y1 = umriss[:, 1].min() - rand, umriss[:, 1].max() + rand
    z0, z1 = -1.25, P['sohle_ferse'] + P['fersenschale'] + P['einstieg_ferse'] + 26
    nx, ny, nz = (int((x1 - x0) / h) + 1, int((y1 - y0) / h) + 1, int((z1 - z0) / h) + 1)
    xs, ys, zs = (x0 + np.arange(nx) * h).astype(F), (y0 + np.arange(ny) * h).astype(F), (z0 + np.arange(nz) * h).astype(F)
    log(f'Gitter {nx}×{ny}×{nz} = {nx * ny * nz / 1e6:.1f} Mio. Voxel')

    # ---------- 2D-Felder ----------
    X2, Y2 = np.meshgrid(xs, ys, indexing='ij')
    innen2 = Path(umriss).contains_points(np.c_[X2.ravel(), Y2.ravel()]).reshape(nx, ny)
    d2 = ((ndi.distance_transform_edt(~innen2) - ndi.distance_transform_edt(innen2)) * h).astype(F)
    d2 = ndi.gaussian_filter(d2, 1.5)                        # glatter Umriss, >0 außen
    T = np.clip(X2 / L, 0, 1).astype(F)
    yc = np.zeros(nx, F); hw = np.ones(nx, F)
    for i in range(nx):
        sp = np.where(innen2[i])[0]
        if len(sp):
            yc[i] = (ys[sp[0]] + ys[sp[-1]]) / 2; hw[i] = max((ys[sp[-1]] - ys[sp[0]]) / 2, 1.0)
        else:
            yc[i] = yc[i - 1] if i else 0
    # Enden: Querschnitt nicht kollabieren lassen
    hw = np.maximum(hw, ndi.maximum_filter1d(hw, int(12 / h)) * 0.6)
    YC, HW = yc[:, None], hw[:, None]

    # Fußbett-Oberfläche zf(x,y)
    dicke = PchipInterpolator([0, 0.15, 0.70, 1.0], [P['sohle_ferse'], P['sohle_ferse'] * 0.97, P['sohle_ballen'], P['sohle_ballen'] * 0.92])(T)
    innen_ab = np.maximum(-d2, 0)
    zf = dicke + P['fersenschale'] * (1 - glatt(0, 14 * P['s'] + 4, innen_ab)) * (1 - glatt(0.22, 0.34, T))
    zf += P['bogen'] * np.exp(-((T - 0.42) / 0.11) ** 2) * glatt(0.0, 0.9, (Y2 - YC) / HW) ** 1.3
    zf += 2.0 * P['s'] * (1 - glatt(0, 8, innen_ab))
    zf = ndi.gaussian_filter(zf, 3).astype(F)
    zf_mitte = np.array([zf[i, int(np.clip((yc[i] - y0) / h, 0, ny - 1))] for i in range(nx)], F)
    zf_mitte = ndi.gaussian_filter1d(np.where(xs < 0, zf_mitte[np.searchsorted(xs, 0)], zf_mitte), 4)

    # Leisten-Höhe H(t) über dem Fußbett
    H = PchipInterpolator([0, 0.30, 0.42, 0.52, 0.64, 0.76, 0.88, 1.0],
                          np.array([170, 160, 108, 76, 57, 44, 34, 24]) * P['s'])(T).astype(F)
    u = np.clip(np.abs(Y2 - YC) / HW, 0, 1)
    dach = (zf_mitte[:, None] + H * (1 - u ** 1.9) ** (1 / 1.9)).astype(F)   # runder Querschnitt

    # ---------- 3D: Hohlraum (Fuß) als glattes Abstandsfeld ----------
    Z = zs[None, None, :]
    hoch = np.maximum(Z - zf[:, :, None], 0)
    seite = d2[:, :, None] + (0.07 + 0.05 * glatt(0.2, 0.3, T) + 0.30 * glatt(0.78, 1.0, T))[:, :, None] * hoch  # oben schmaler, Zehe rund
    hohl_f = MX([seite, zf[:, :, None] - Z, Z - dach[:, :, None]])
    del hoch, seite
    # in echtes Abstandsfeld umrechnen und glätten
    m = hohl_f < 0
    hohl = (ndi.distance_transform_edt(~m) - ndi.distance_transform_edt(m)).astype(F) * h
    del hohl_f, m
    hohl = ndi.gaussian_filter(hohl, 3.0)                     # >0 außerhalb des Fußes
    log('Hohlraum')

    # ---------- Einstiegs-Linie ----------
    t1 = np.clip(xs / L, 0, 1)
    k = PchipInterpolator([0.0, 0.10, 0.30, 0.48, 0.56, 0.63, 1.0],
                          [P['einstieg_ferse'], P['einstieg_ferse'] * 0.95, P['einstieg_seite'] * 1.04,
                           P['einstieg_seite'], P['einstieg_seite'] * 1.5, 300, 300])(t1)
    z_auf = (zf_mitte + k).astype(F)
    ZA = z_auf[:, None, None]

    # ---------- Oberschuh ----------
    w = P['wand']
    schale = MX([-hohl, hohl - w, Z - ZA])
    # Polsterrand: Wulst entlang der Öffnung (außen), rund
    wulst_r = 2.4 if P['kind'] else 3.0
    rim = np.sqrt(np.maximum(hohl - w * 0.5, 0) ** 2 * 0 + (hohl - (w + wulst_r) * 0.5) ** 2 + (Z - (ZA - wulst_r)) ** 2) - wulst_r
    rim = np.maximum(rim, -hohl)
    schale = smin(schale, rim, 1.5)
    log('Schale')

    # Voronoi-Perforation in einer Zone mit geschwungener Unterkante (dynamisches Seitenband)
    tt3 = T[:, :, None]
    unter = zf_mitte[:, None, None] + (PchipInterpolator([0, 0.15, 0.35, 0.65, 0.85, 1.0],
                                        np.array([40, 34, 18, 10, 9, 12]) * P['s'] + 4)(np.clip(xs / L, 0, 1)))[:, None, None].astype(F)
    zone_aus = MX([unter - Z, Z - (ZA - (wulst_r * 2 + 4)), (0.10 * L - X2[:, :, None]) + 0 * Z, X2[:, :, None] - 0.94 * L + 0 * Z])
    kandidat = (schale < 3.5) & (zone_aus < 6)   # breites Band um die Wand, damit nichts 'hineinblutet'
    idx = np.argwhere(kandidat)
    pts = np.c_[xs[idx[:, 0]], ys[idx[:, 1]], zs[idx[:, 2]]]
    rng = np.random.default_rng(int(eu * 10))
    a = P['loch_abstand']
    ordn = rng.permutation(len(pts))
    zellen = np.floor((pts[ordn] + rng.uniform(0, a, 3)) / a).astype(np.int64)
    _, erste = np.unique(zellen, axis=0, return_index=True)
    saat = pts[ordn[erste]]
    baum = cKDTree(saat); weg = set()
    for i, j in sorted(baum.query_pairs(a * 0.62)):
        if i not in weg: weg.add(j)
    saat = np.array([p for i, p in enumerate(saat) if i not in weg])
    dd, _ = cKDTree(saat).query(pts, k=2)
    kante = ((dd[:, 1] - dd[:, 0]) / 2).astype(F)               # Abstand zur Zellgrenze
    loch = np.full(schale.shape, 99, F)
    # Loch-Feld: negativ im Loch; schrumpft weich zum Zonenrand hin
    loch[idx[:, 0], idx[:, 1], idx[:, 2]] = P['steg'] / 2 - kante + np.maximum(zone_aus[idx[:, 0], idx[:, 1], idx[:, 2]] + 3.0, 0) * 0.9
    schale = smax(schale, -loch, 0.8)
    del loch, kandidat, zone_aus
    log(f'Perforation: {len(saat)} Zellen')

    # Zierlinie: runder Wulst entlang der Unterkante der Lochzone (Ferse -> Zehe)
    wulst = np.sqrt((Z - (unter - 3.0)) ** 2 + (hohl - w) ** 2) - (1.5 if P['kind'] else 1.9)
    wulst = MX([wulst, Z - (ZA - 4), (0.06 * L - X2[:, :, None]) + 0 * Z, X2[:, :, None] - 0.96 * L + 0 * Z])
    schale = smin(schale, wulst, 1.2)
    # 'Layer'-Rillen an der Fersenkappe: waagrechte Rillen in der Außenhaut (Markenmotiv)
    p_r = 2.6 if P['kind'] else 3.2
    streifen = np.abs(np.mod(Z, p_r) - p_r / 2) - 0.55
    rillen = MX([streifen, (w - 0.7) - hohl, (zf_mitte[:, None, None] + 6) - Z, Z - (unter - 7.5),
                 Z - (ZA - (wulst_r * 2 + 3)), X2[:, :, None] - 0.30 * L + 0 * Z])
    schale = smax(schale, -rillen, 0.3)
    del wulst, rillen, streifen

    # Fersenlasche mit Griffloch (Hilfe beim Reinschlüpfen)
    i0 = np.searchsorted(xs, 0)
    zh = z_auf[i0]
    def box(cx, cy, cz, ax, ay, az, r):
        q = np.stack(np.broadcast_arrays(np.abs(X2[:, :, None] - cx) - ax, np.abs(Y2[:, :, None] - cy) - ay, np.abs(Z - cz) - az))
        return np.linalg.norm(np.maximum(q, 0), axis=0) + np.minimum(q.max(0), 0) - r
    lh = 16 * P['s'] + 6
    lasche = box(-w / 2 - 0.6, yc[i0], zh + lh / 2 - 6, w / 2 + 0.4, 7 * P['s'] + 3, lh / 2 + 3, 2.2)
    griff = box(-w / 2 - 0.6, yc[i0], zh + lh - 7.5, 5, 3.5 * P['s'] + 2.5, 2.2 * P['s'] + 1.5, 1.2)
    lasche = smax(lasche, -griff, 0.8)
    schale = smin(schale, lasche, 2.0)
    log('Lasche')

    # ---------- Sohle ----------
    aussen = d2[:, :, None] - (w + P['flare']) + 0 * Z           # Sohlenumriss
    oben = Z - zf[:, :, None]
    lauf = MX([aussen, oben, Z - P['laufsohle'], -Z])
    ring = MX([aussen, -(aussen + 2.2), Z - P['rand_h'], -Z])
    bett = MX([aussen, oben, (zf[:, :, None] - P['fussbett']) - Z])
    zelle = (P['gyroid_zelle'][0] + (P['gyroid_zelle'][1] - P['gyroid_zelle'][0]) * (1 - glatt(0.25, 0.6, T)))[:, :, None]
    om = 2 * np.pi / zelle
    Xg, Yg = X2[:, :, None], Y2[:, :, None]
    g = np.sin(om * Xg) * np.cos(om * Yg) + np.sin(om * Yg) * np.cos(om * Z) + np.sin(om * Z) * np.cos(om * Xg)
    gyroid = np.abs(g) / (om * 1.12) - P['gyroid_wand'] / 2      # ~ Abstand zur Gyroid-Mittelfläche
    gyroid = MX([gyroid, aussen, oben, -Z])
    del g
    sohle = smin(smin(smin(lauf, ring, 1.2), bett, 1.2), gyroid, 0.6)
    del lauf, ring, bett, gyroid
    # Profil: Dreiecksraster-Rillen + 3 Biegerillen (vom Boden aus)
    a6 = 7.0 * P['s'] + 3
    q, r = X2 / a6, Y2 / a6
    tri = lambda v: np.abs(v - np.round(v)) * a6
    rille = MN([tri(q), tri(0.5 * q + 0.866 * r), tri(-0.5 * q + 0.866 * r)]) - 0.55
    rille3 = MX([rille[:, :, None] + 0 * Z, Z - 1.5, d2[:, :, None] - (w + P['flare'] - 2.6)])
    biege = np.min([np.abs(X2 - tb * L) for tb in (0.63, 0.70, 0.77)], axis=0) - 1.3
    biege3 = MX([biege[:, :, None] + 0 * Z, Z - 3.2, d2[:, :, None] - (w + P['flare'] - 1.2)])
    sohle = smax(sohle, -np.minimum(rille3, biege3), 0.4)
    del rille3, biege3
    log('Sohle')

    # ---------- Zusammenführen ----------
    form = smin(schale, sohle, 2.0)
    form = smax(form, -hohl, 1.0)          # Fuß-Hohlraum frei (innen gerundet)
    form = np.maximum(form, -(Z - 0.0))    # Boden exakt flach bei z = 0
    del schale, sohle
    log('Marching Cubes …')
    verts, faces, _, _ = measure.marching_cubes(form, 0.0, spacing=(h, h, h))
    verts += np.array([x0, y0, z0])
    mesh = trimesh.Trimesh(verts, faces, process=True)
    if mesh.volume < 0:
        mesh.invert()
    # nur das größte zusammenhängende Teil behalten (keine Krümel)
    teile = mesh.split(only_watertight=False)
    if len(teile) > 1:
        groessen = sorted([len(t.faces) for t in teile], reverse=True)
        log(f'{len(teile) - 1} Kleinteile entfernt (größte: {groessen[1:6]})')
        mesh = max(teile, key=lambda m: len(m.faces))
    mesh.vertices[:, 2] -= mesh.vertices[:, 2].min()
    log(f'Netz: {len(mesh.faces) / 1e6:.2f} Mio. Dreiecke, wasserdicht={mesh.is_watertight}')
    P['sohle_oben'] = float(zf.max())
    return mesh, P


def vereinfachen(mesh, ziel=900_000):
    """Dreiecke reduzieren; nur das (wasserdichte) Hauptteil behalten."""
    import fast_simplification
    if len(mesh.faces) > ziel:
        v, f = fast_simplification.simplify(mesh.vertices.astype(np.float32), mesh.faces, 1 - ziel / len(mesh.faces), agg=7)
        mesh = trimesh.Trimesh(v, f, process=True)
    import pymeshfix                      # repariert Engstellen nach dem Reduzieren -> wasserdicht
    mf = pymeshfix.MeshFix(mesh.vertices.astype(np.float64), mesh.faces.astype(np.int32))
    mf.repair(joincomp=False, remove_smallest_components=True)
    mesh = trimesh.Trimesh(mf.points, mf.faces, process=True)
    if mesh.volume < 0:
        mesh.invert()
    return mesh


def druckplatte(teile, abstand=8, platte=256):
    """Teile auf die P2S-Platte legen: einzeln diagonal gedreht oder als Paar nebeneinander."""
    ergebnis = []
    if len(teile) == 1:
        m = teile[0].copy()
        best = (1e9, 0)
        for a in np.radians(np.arange(0, 90.1, 0.5)):
            r = m.vertices[::5, :2] @ np.array([[np.cos(a), -np.sin(a)], [np.sin(a), np.cos(a)]]).T
            e = (r.max(0) - r.min(0)).max()
            if e < best[0]: best = (e, a)
        m.apply_transform(trimesh.transformations.rotation_matrix(best[1], [0, 0, 1]))
        ergebnis = [m]
    else:
        x = 0
        for m in teile:  # nebeneinander quer (Länge entlang y)
            m = m.copy(); m.apply_transform(trimesh.transformations.rotation_matrix(np.pi / 2, [0, 0, 1]))
            m.apply_translation([x - m.bounds[0, 0], 0, 0]); x = m.bounds[1, 0] + abstand
            ergebnis.append(m)
    alle = trimesh.util.concatenate(ergebnis)
    verschub = np.array([platte / 2, platte / 2, 0]) - np.r_[(alle.bounds[0, :2] + alle.bounds[1, :2]) / 2, alle.bounds[0, 2]]
    for m in ergebnis: m.apply_translation(verschub)
    alle.apply_translation(verschub)
    passt = bool((alle.bounds[0, :2] >= 0).all() and (alle.bounds[1, :2] <= platte).all() and alle.bounds[1, 2] <= platte)
    return alle, passt


def analyse(mesh, P):
    ext = mesh.extents
    xy = mesh.vertices[::5, :2]
    best = (1e9, 0)
    for a in np.radians(np.arange(0, 90.1, 0.5)):
        c, s = np.cos(a), np.sin(a)
        rx = xy @ np.array([[c, -s], [s, c]]).T
        e = (rx.max(0) - rx.min(0)).max()
        if e < best[0]:
            best = (e, round(float(np.degrees(a)), 1))
    n, A = mesh.face_normals, mesh.area_faces
    zmin = mesh.triangles[:, :, 2].min(1)
    ueber_oben = (n[:, 2] < -0.70) & (zmin > P['sohle_oben'] + 3)
    vol = abs(mesh.volume) / 1000
    return dict(
        eu=P['eu'], masse_mm=[round(float(x), 1) for x in ext], volumen_cm3=round(vol, 1),
        gewicht_tpu90a_g=round(vol * 1.22), gerade_passt=bool(max(ext[:2]) <= 256 and ext[2] <= 256),
        diagonal_rahmen_mm=round(float(best[0]), 1), diagonal_winkel=best[1], diagonal_passt=bool(best[0] <= 252 and ext[2] <= 256),
        ueberhang_oberschuh_cm2=round(float(A[ueber_oben].sum()) / 100, 1), dreiecke=len(mesh.faces), wasserdicht=bool(mesh.is_watertight),
    )


if __name__ == '__main__':
    import os
    os.makedirs('ausgabe', exist_ok=True)
    eu = float(sys.argv[1]) if len(sys.argv) > 1 else 30
    m, P = baue(eu)
    m = vereinfachen(m, 600_000 if P['kind'] else 1_000_000)
    info = analyse(m, P)
    links = m.copy(); links.vertices[:, 1] *= -1; links.invert()
    n = f'ausgabe/flux_eu{int(eu)}'
    m.export(n + '_rechts.stl'); links.export(n + '_links.stl')
    # Druckfertige Platten (P2S 256 x 256 mm)
    paar, passt_paar = druckplatte([links, m])
    if passt_paar:
        paar.export(n + '_DRUCK_paar.3mf'); info['druck'] = 'Paar auf einer Platte'
    else:
        for seite, teil in (('links', links), ('rechts', m)):
            platte, passt = druckplatte([teil])
            platte.export(n + f'_DRUCK_{seite}.3mf')
        info['druck'] = 'je Schuh eine Platte (diagonal gedreht)' + ('' if passt else ' – PASST NICHT!')
    info['wasserdicht'] = bool(m.is_watertight)
    json.dump(info, open(n + '_info.json', 'w'), ensure_ascii=False, indent=2)
    log(json.dumps(info, ensure_ascii=False))

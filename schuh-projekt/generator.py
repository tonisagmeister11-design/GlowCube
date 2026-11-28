"""
Layerwerk STRATA – parametrischer Lauf-Sneaker aus TPU, Schuh in einem Stück + flache Zunge.

Silhouette & Aufbau
  Sohle      Laufsohle mit Profil und Biegerillen; Zwischensohle mit geschlossener Seitenwand,
             FENSTER zeigen das Gyroid-Dämpfungsgitter; Ferse ausgestellt (Heel-Flare),
             Sohle zieht sich vorne als Zehenschutz und hinten als Fersenschale hoch.
  Fußbett    Fersenschale, Längsgewölbe-Stütze, Randwulst
  Oberschuh  enge, sportliche Leistenform; gepolsterter Kragen, tief an den Knöcheln,
             hinten hochgezogene, ausgestellte Fersenlasche;
             Schnürung: offene Schnürzone mit Ösenleisten (Ösen), Zunge separat;
             3 'Strata'-Stützrippen je Seite von der Sohle zu den Ösen (umschließen den Fuß beim Schnüren);
             Mesh-Zonen (feine Voronoi-Perforation) an Vorfuß & Seiten; Layer-Rillen an der Fersenkappe.
  Zunge      flach gedruckt (biegt sich aus TPU von selbst), perforiert, Schnürsenkel-Schlaufe.

Druck: Boden flach -> Sohle ohne Stützen; nur das Dach der Zehenkappe braucht Stützen.
Zweifarbig: bei 'farbwechsel_mm' Pause einlegen und TPU-Spule tauschen (Sohle hell / Schaft dunkel).

Aufruf:  python3 generator.py 45      (oder 30, oder jede andere EU-Größe)
"""
import sys, json, time, os
import numpy as np
from scipy import ndimage as ndi
from scipy.interpolate import PchipInterpolator
from scipy.spatial import cKDTree
from skimage import measure
from matplotlib.path import Path
import trimesh
from functools import reduce

T0 = time.time()
def log(*a):
    print(f'[{time.time() - T0:6.1f}s]', *a, flush=True)

F = np.float32
def MX(l): return reduce(np.maximum, l)
def MN(l): return reduce(np.minimum, l)

def glatt(a, b, v):
    u = np.clip((v - a) / (b - a), 0, 1); return u * u * (3 - 2 * u)

def smin(a, b, k):
    hh = np.maximum(k - np.abs(a - b), 0) / k
    return np.minimum(a, b) - hh * hh * k * 0.25

def smax(a, b, k):
    return -smin(-a, -b, k)


def parameter(eu):
    kind = eu < 36
    L = eu * 20.0 / 3.0 + (0 if kind else 3)     # Leistenlänge -> ~10 / 15 mm Zehenspiel
    s = L / 300.0
    return dict(
        eu=eu, L=L, kind=kind, s=s, h=0.5,
        breite=L * (0.395 if kind else 0.372),     # Leisten-Ballenbreite
        wand=1.8 if kind else 2.0,
        flare=2.5 if kind else 3.0,                # seitlicher Sohlenüberstand
        heel_flare=4.0 if kind else 6.5,           # zusätzlich an der Ferse
        sohle_ferse=21.0 if kind else 29.0,        # Stack bis Fußbett
        sohle_ballen=14.0 if kind else 19.0,       # -> Sprengung 7 / 10 mm
        laufsohle=2.4 if kind else 2.8,
        fussbett=2.2 if kind else 2.5,
        skin=1.8 if kind else 2.0,                 # Seitenwand der Zwischensohle
        gyroid_zelle=(7.0, 8.5) if kind else (9.5, 11.5),
        gyroid_wand=0.9 if kind else 0.95,
        loch_abstand=4.6 if kind else 5.6,         # Raster des Engineered Mesh
        steg=1.9 if kind else 2.2,
        bogen=9.0 * s, fersenschale=5.0 * s,
        kragen_ferse=50.0 * s + (8 if kind else 10),
        kragen_knoechel=38.0 * s + 6,
        oesen=5 if kind else 6, oese_r=2.0 if kind else 2.4,
    )


def grundriss(P):
    """Leisten-Umriss (rechter Fuß, x Ferse->Zehe, +y medial) – sportlich schlank, Zehe leicht spitz."""
    L, B = P['L'], P['breite'] / 2
    t  = np.array([0.00, 0.04, 0.10, 0.20, 0.32, 0.45, 0.58, 0.68, 0.74, 0.82, 0.90, 0.96, 1.00])
    me = np.array([0.62, 0.62, 0.66, 0.68, 0.60, 0.58, 0.84, 0.98, 1.00, 0.96, 0.84, 0.70, 0.58])
    la = np.array([0.66, 0.66, 0.70, 0.74, 0.80, 0.86, 0.96, 1.00, 0.97, 0.86, 0.70, 0.54, 0.44])
    tt = np.linspace(0, 1, 500)
    kf = np.clip(tt / 0.13, 0, 1); kz = np.clip((1 - tt) / 0.19, 0, 1)
    rund = np.sqrt(1 - (1 - kf) ** 2) * (1 - (1 - kz) ** 2) ** 0.62     # Zehe etwas spitzer
    fm, fl = PchipInterpolator(t, me)(tt) * rund, PchipInterpolator(t, la)(tt) * rund
    versatz = PchipInterpolator([0, 0.6, 0.85, 1.0], [0, 0, 0.07, 0.13])(tt) * B
    x = tt * L
    return np.vstack([np.c_[x, versatz + fm * B], np.c_[x[::-1], (versatz - fl * B)[::-1]]])


def seg_abstand(PX, PZ, a, b):
    """Abstand der Punkte (PX,PZ) zur Strecke a-b in der Seitenansicht (x,z)."""
    ax, az = a; bx, bz = b
    vx, vz = bx - ax, bz - az
    t = np.clip(((PX - ax) * vx + (PZ - az) * vz) / (vx * vx + vz * vz), 0, 1)
    return np.sqrt((PX - ax - t * vx) ** 2 + (PZ - az - t * vz) ** 2)


def baue(eu):
    P = parameter(eu)
    L, h, s = P['L'], P['h'], P['s']
    log(f'EU {eu:g}: Leisten {L:.0f} × {P["breite"]:.0f} mm')
    umriss = grundriss(P)

    rand = P['wand'] + P['flare'] + P['heel_flare'] + 6
    x0, x1 = -rand - 6, L + rand
    y0, y1 = umriss[:, 1].min() - rand, umriss[:, 1].max() + rand
    z0, z1 = -1.25, P['sohle_ferse'] + P['fersenschale'] + P['kragen_ferse'] + 30
    nx, ny, nz = (int((x1 - x0) / h) + 1, int((y1 - y0) / h) + 1, int((z1 - z0) / h) + 1)
    xs, ys, zs = (x0 + np.arange(nx) * h).astype(F), (y0 + np.arange(ny) * h).astype(F), (z0 + np.arange(nz) * h).astype(F)
    log(f'Gitter {nx}×{ny}×{nz} = {nx * ny * nz / 1e6:.1f} Mio. Voxel')

    # ---------- 2D ----------
    X2, Y2 = np.meshgrid(xs, ys, indexing='ij')
    innen2 = Path(umriss).contains_points(np.c_[X2.ravel(), Y2.ravel()]).reshape(nx, ny)
    d2 = ((ndi.distance_transform_edt(~innen2) - ndi.distance_transform_edt(innen2)) * h).astype(F)
    d2 = ndi.gaussian_filter(d2, 1.5)
    T = np.clip(X2 / L, 0, 1).astype(F)
    tx = np.clip(xs / L, 0, 1)
    yc = np.zeros(nx, F); hw = np.ones(nx, F)
    for i in range(nx):
        sp = np.where(innen2[i])[0]
        if len(sp):
            yc[i] = (ys[sp[0]] + ys[sp[-1]]) / 2; hw[i] = max((ys[sp[-1]] - ys[sp[0]]) / 2, 1.0)
        else:
            yc[i] = yc[i - 1] if i else 0
    hw = np.maximum(hw, ndi.maximum_filter1d(hw, int(12 / h)) * 0.6)
    yc = ndi.gaussian_filter1d(yc, 6)
    YC, HW = yc[:, None], hw[:, None]
    Xg, Yg = X2[:, :, None], Y2[:, :, None]

    # Fußbett zf(x,y)
    dicke = PchipInterpolator([0, 0.15, 0.70, 1.0], [P['sohle_ferse'], P['sohle_ferse'] * 0.97, P['sohle_ballen'], P['sohle_ballen'] * 0.90])(T)
    innen_ab = np.maximum(-d2, 0)
    zf = dicke + P['fersenschale'] * (1 - glatt(0, 14 * s + 4, innen_ab)) * (1 - glatt(0.22, 0.34, T))
    zf += P['bogen'] * np.exp(-((T - 0.42) / 0.11) ** 2) * glatt(0.0, 0.9, (Y2 - YC) / HW) ** 1.3
    zf += 2.0 * s * (1 - glatt(0, 8, innen_ab))
    zf = ndi.gaussian_filter(zf, 3).astype(F)
    zfm = np.array([zf[i, int(np.clip((yc[i] - y0) / h, 0, ny - 1))] for i in range(nx)], F)
    zfm = ndi.gaussian_filter1d(np.where(xs < 0, zfm[np.searchsorted(xs, 0)], zfm), 4)
    ZFM = zfm[:, None, None]

    # Leisten-Höhe: sportlich flach an der Zehe
    # Spannhöhe: hinten Bein (wird vom Kragen abgeschnitten), ab dem Rist echte Fußrücken-Höhe
    H = PchipInterpolator([0, 0.20, 0.30, 0.36, 0.44, 0.52, 0.64, 0.76, 0.88, 1.0],
                          np.array([170, 165, 120, 88, 80, 74, 58, 43, 31, 20]) * s)(T).astype(F)
    u = np.clip(np.abs(Y2 - YC) / HW, 0, 1)
    dach = (zfm[:, None] + H * (1 - u ** 1.8) ** (1 / 1.8)).astype(F)

    # ---------- Hohlraum ----------
    Z = zs[None, None, :]
    hoch = np.maximum(Z - zf[:, :, None], 0)
    seite = d2[:, :, None] + (0.08 + 0.05 * glatt(0.2, 0.3, T) + 0.32 * glatt(0.78, 1.0, T))[:, :, None] * hoch
    m = MX([seite, zf[:, :, None] - Z, Z - dach[:, :, None]]) < 0
    del hoch, seite
    hohl = (ndi.distance_transform_edt(~m) - ndi.distance_transform_edt(m)).astype(F) * h
    del m
    hohl = ndi.gaussian_filter(hohl, 3.0)
    log('Hohlraum')

    w = P['wand']
    # ---------- Schnürzone (Throat) – 2D-Abstandsfeld ----------
    t_a, t_e = 0.33, 0.71                               # Beginn (am Kragen) / Ende (Richtung Zehe)
    tw = PchipInterpolator([0, t_a, 0.55, t_e, 1], np.array([17, 17, 13, 9, 9]) * s + 2)(T)   # halbe Breite
    dy = np.abs(Y2 - YC)
    thr = MX([dy - tw, (t_a * L - X2), (X2 - t_e * L)])
    thr = ndi.gaussian_filter(thr.astype(F), 4.0)   # runde Ecken
    THR = thr[:, :, None]
    oben_zone = Z - (ZFM + 22 * s + 6)                   # nur oben am Spann (>0 = oben)

    # ---------- Kragen ----------
    k = PchipInterpolator([0.0, 0.06, 0.18, 0.28, 0.36, 0.42, 0.47, 1.0],
                          [P['kragen_ferse'], P['kragen_ferse'] * 0.94, P['kragen_knoechel'], P['kragen_knoechel'] * 1.10,
                           P['kragen_knoechel'] * 1.30, P['kragen_knoechel'] * 1.7, 300, 300])(tx)
    za = (zfm + k).astype(F)
    # hochgezogene Fersenlasche hinten Mitte
    lasche = (11 * s + 3) * np.exp(-((Y2 - YC) / (8 * s + 3)) ** 2) * (1 - glatt(0.0, 0.09, T))
    ZA = za[:, None, None] + lasche[:, :, None]

    # ---------- Oberschuh-Schale ----------
    # Lasche hinten leicht nach außen ausgestellt (Heel-Pull-Flare)
    ausstell = np.maximum(Z - za[:, None, None] + 4, 0) * 0.35 * (1 - glatt(0.0, 0.08, T))[:, :, None]
    schale = MX([-hohl, hohl - w - ausstell, Z - ZA])
    del ausstell
    # Schnürzone öffnen
    schale = smax(schale, -MX([THR, -oben_zone]), 0.8)
    # Polsterwulst am Kragen
    wr = 2.6 if P['kind'] else 3.2
    rim = np.sqrt((hohl - (w + wr) * 0.5) ** 2 + (Z - (ZA - wr)) ** 2) - wr
    rim = MX([rim, -hohl, -THR + 0 * Z])
    schale = smin(schale, rim, 1.5)
    # Ösenleisten: erhabenes Band + runder Rand entlang der Schnürzone
    begrenzt = MX([Z - (ZA - wr), (t_a * L - 3) - Xg + 0 * Z])       # nicht über den Kragen, nicht hinter die Schnürzone
    leiste = MX([-hohl, hohl - (w + 1.6), THR - (9 * s + 3), -THR, -oben_zone, begrenzt])
    kante = MX([np.sqrt((THR - 1.6) ** 2 + (hohl - w * 0.6) ** 2) - 1.9, -oben_zone, begrenzt])
    schale = smin(smin(schale, leiste, 1.2), kante, 1.0)
    del rim, leiste, kante, begrenzt
    log('Schale, Kragen, Ösenleisten')

    # Ösen (senkrechte Löcher durch die Ösenleiste)
    oesen = []
    for tt in np.linspace(t_a + 0.035, t_e - 0.035, P['oesen']):
        i = int((tt * L - x0) / h)
        for sgn in (1, -1):
            ox, oy = tt * L, yc[i] + sgn * (float(np.interp(tt, [0, t_a, 0.55, t_e, 1], np.array([17, 17, 13, 9, 9]) * s + 2)) + 4.3 * s + 1.9)
            oesen.append((ox, oy))
    loch_o = MN([np.sqrt((X2 - ox) ** 2 + (Y2 - oy) ** 2) - P['oese_r'] for ox, oy in oesen])[:, :, None] + 0 * Z
    schale = smax(schale, -MX([loch_o, -oben_zone + 3]), 0.5)
    del loch_o

    # Strata-Rippen: je Seite 3 Stützrippen von der Sohle zu den Ösen (Seitenansicht-Kurven)
    rippen = None
    z_hoch = float(zfm.mean()) + 70 * s
    for (ta, tb) in [(0.24, 0.40), (0.36, 0.47), (0.50, 0.55)]:
        d = seg_abstand(Xg + 0 * Z, Z + 0 * Xg, (ta * L, float(np.interp(ta * L, xs, zfm)) + 2), (tb * L, z_hoch))
        r = MX([np.sqrt(np.maximum(d - 1.6, 0) ** 2 + (hohl - w) ** 2) - (1.8 if P['kind'] else 2.2), -THR + 1.0])
        rippen = r if rippen is None else np.minimum(rippen, r)
    log('Rippen')

    # Mesh-Perforation: Vorfuß-Kappe + Seitenfelder zwischen den Rippen; nicht an Leiste/Kragen/Kappen
    zone_aus = MX([(ZFM + 9 * s + 4) - Z, Z - (ZA - (wr * 2 + 4)), (9 * s + 5) - THR, 0.20 * L - Xg + 0 * Z, Xg - 0.95 * L + 0 * Z])
    zone_aus = np.maximum(zone_aus, -(rippen - 2.0))     # Abstand zu Rippen halten
    # Engineered Mesh: runde Löcher auf einem raumzentrierten Raster, Größe wächst zur Zonenmitte
    a = P['loch_abstand']
    def zu_gitter(v, off): return np.abs(np.mod(v + off, a) - a / 2)
    dg1 = np.sqrt(zu_gitter(Xg, 0) ** 2 + zu_gitter(Yg, 0) ** 2 + zu_gitter(Z, 0) ** 2)
    dg2 = np.sqrt(zu_gitter(Xg, a / 2) ** 2 + zu_gitter(Yg, a / 2) ** 2 + zu_gitter(Z, a / 2) ** 2)
    rmax = 1.5 if P['kind'] else 1.9
    radius = rmax * glatt(0.0, 7.0, -zone_aus)
    loch = np.minimum(dg1, dg2) - radius
    loch = np.where(radius > 0.45, loch, 9.0).astype(F)          # zu kleine Löcher weglassen
    schale = smax(schale, -loch, 0.4)
    del loch, dg1, dg2, radius, zone_aus
    schale = smin(schale, rippen, 1.2)
    del rippen
    log('Mesh')

    # Layer-Rillen an der Fersenkappe (Markenmotiv)
    p_r = 2.6 if P['kind'] else 3.0
    streifen = np.abs(np.mod(Z, p_r) - p_r / 2) - 0.5
    rillen = MX([streifen, (w - 0.7) - hohl, (ZFM + 12 * s + 6) - Z, Z - (ZA - (wr * 2 + 3)), Xg - 0.17 * L + 0 * Z])
    schale = smax(schale, -rillen, 0.3)
    del rillen, streifen

    # ---------- Sohle ----------
    flare = (w + P['flare'] + P['heel_flare'] * (1 - glatt(0.05, 0.30, T))).astype(F)
    aussen = d2[:, :, None] - flare[:, :, None]                     # >0 außerhalb der Sohle
    # Sohlenlinie (wie hoch die Zwischensohle an der Seite geht): hinten & vorne hochgezogen
    linie = zfm + PchipInterpolator([0, 0.12, 0.30, 0.60, 0.85, 0.95, 1.0],
                                    np.array([9, 7, 2, 1.5, 2.5, 6, 9]) * s + 1)(tx)
    LINIE = linie[:, None, None]
    oben = Z - zf[:, :, None]
    lauf = MX([aussen, oben, Z - P['laufsohle'], -Z])
    haut = MX([aussen, -(aussen + P['skin']), Z - LINIE, -Z])             # geschlossene Seitenwand
    bett = MX([aussen, oben, (zf[:, :, None] - P['fussbett']) - Z])
    zelle = (P['gyroid_zelle'][0] + (P['gyroid_zelle'][1] - P['gyroid_zelle'][0]) * (1 - glatt(0.25, 0.6, T)))[:, :, None]
    om = 2 * np.pi / zelle
    g = np.sin(om * Xg) * np.cos(om * Yg) + np.sin(om * Yg) * np.cos(om * Z) + np.sin(om * Z) * np.cos(om * Xg)
    gyroid = MX([np.abs(g) / (om * 1.12) - P['gyroid_wand'] / 2, aussen + P['skin'] * 0.6, oben, -Z])   # bleibt hinter der Seitenwand
    del g
    sohle = smin(smin(smin(lauf, haut, 1.0), bett, 1.2), gyroid, 0.6)
    del lauf, bett, gyroid, haut
    # Fenster in der Seitenwand (Seitenansicht, abgerundet) -> Gitter sichtbar
    def fenster(xa, xb, za_, zb_, r):
        cx, cz, ax, az = (xa + xb) / 2, (za_ + zb_) / 2, (xb - xa) / 2 - r, (zb_ - za_) / 2 - r
        qx, qz = np.abs(Xg - cx) - ax + 0 * Z, np.abs(Z - cz) - az + 0 * Xg
        return np.sqrt(np.maximum(qx, 0) ** 2 + np.maximum(qz, 0) ** 2) + np.minimum(np.maximum(qx, qz), 0) - r
    zfa = lambda t: float(np.interp(t * L, xs, zfm))
    lo = P['laufsohle'] + 2.2
    f1 = fenster(0.03 * L, 0.30 * L, lo, zfa(0.15) - P['fussbett'] - 3.0, 3.0 * s + 1)
    f2 = fenster(0.36 * L, 0.52 * L, lo, zfa(0.45) - P['fussbett'] - 3.5, 2.5 * s + 1)
    f3 = fenster(0.58 * L, 0.84 * L, lo, zfa(0.70) - P['fussbett'] - 2.6, 2.0 * s + 1)
    fen = MX([np.minimum(np.minimum(f1, f2), f3), -(aussen + P['skin'] + 0.3)])   # nur durch die Haut
    sohle = smax(sohle, -fen, 0.8)
    del f1, f2, f3, fen
    # Profil + Biegerillen
    a6 = 7.0 * s + 3
    q, r_ = X2 / a6, Y2 / a6
    tri = lambda v: np.abs(v - np.round(v)) * a6
    rille = MN([tri(q), tri(0.5 * q + 0.866 * r_), tri(-0.5 * q + 0.866 * r_)]) - 0.55
    rille3 = MX([rille[:, :, None] + 0 * Z, Z - 1.5, aussen + 2.4])
    biege = MN([np.abs(X2 - tb * L) for tb in (0.63, 0.70, 0.77)]) - 1.3
    biege3 = MX([biege[:, :, None] + 0 * Z, Z - 3.2, aussen + 1.0])
    sohle = smax(sohle, -np.minimum(rille3, biege3), 0.4)
    del rille3, biege3, aussen
    log('Sohle')

    # ---------- Zusammenführen ----------
    form = smin(schale, sohle, 1.6)
    form = smax(form, -hohl, 1.0)
    form = np.maximum(form, -Z)
    del schale, sohle
    log('Marching Cubes …')
    verts, faces, _, _ = measure.marching_cubes(form, 0.0, spacing=(h, h, h))
    verts += np.array([x0, y0, z0])
    mesh = trimesh.Trimesh(verts, faces, process=True)
    if mesh.volume < 0:
        mesh.invert()
    mesh = max(mesh.split(only_watertight=False), key=lambda m: len(m.faces))
    mesh.vertices[:, 2] -= mesh.vertices[:, 2].min()
    log(f'Netz: {len(mesh.faces) / 1e6:.2f} Mio. Dreiecke, wasserdicht={mesh.is_watertight}')
    P['sohle_oben'] = float(zf.max())
    P['farbwechsel_mm'] = round(float(np.percentile(linie[(tx > 0.3) & (tx < 0.6)], 50)) + 0.0, 1)
    P['zunge'] = dict(laenge=(t_e - t_a) * L + 34 * s + 14, breite=2 * (17 * s + 2) + 22 * s + 8)
    return mesh, P


def zunge(P):
    """Flache Zunge (separat drucken). Perforiert, mit Schnürsenkel-Schlaufe und Layer-Streifen."""
    h = 0.4
    Lz, Bz, d = P['zunge']['laenge'], P['zunge']['breite'], (2.2 if P['kind'] else 2.6)
    xs = np.arange(-4, Lz + 4, h); ys = np.arange(-Bz / 2 - 4, Bz / 2 + 4, h); zs = np.arange(-1.2, d + 6, h) + 0.31   # nicht genau auf Ober-/Unterkante legen
    X, Y, Z = np.meshgrid(xs, ys, zs, indexing='ij')
    t = np.clip(X / Lz, 0, 1)
    halb = Bz / 2 * (0.78 + 0.22 * np.sin(np.pi * np.clip(t * 0.9 + 0.1, 0, 1)))   # oben breiter/rund
    umr = MX([np.abs(Y) - halb, -X, X - Lz])
    umr = smax(umr, np.sqrt(np.maximum(X - (Lz - Bz * 0.45), 0) ** 2 + Y ** 2) - Bz * 0.45 - 0.01 + 0 * Z * 0, 0.1)
    vorne = np.sqrt(np.maximum(Bz * 0.40 - X, 0) ** 2 + (np.maximum(np.abs(Y) - Bz * 0.10, 0)) ** 2) - Bz * 0.40   # vorne rund
    umr = smax(umr, vorne, 0.5)
    platte = MX([umr, -Z, Z - d])
    # Perforation (Rasterlöcher) im mittleren Bereich
    a = 5.0 if P['kind'] else 6.0
    gx, gy = np.mod(X, a) - a / 2, np.mod(Y + (np.floor(X / a) % 2) * a / 2, a) - a / 2
    loecher = MX([np.sqrt(gx ** 2 + gy ** 2) - 1.3, umr + 5, X - Lz * 0.74, 8 - X])   # nur innen, Rand bleibt geschlossen
    platte = smax(platte, -loecher, 0.3)
    # Layer-Streifen oben (Markenzeichen) + Schlaufe für den Schnürsenkel
    xs0 = Lz * 0.80
    streifen = MN([MX([np.abs(X - (xs0 + i * 3.2)) - 0.9, np.abs(Y) - Bz * 0.22, Z - d - 0.9, -Z]) for i in range(3)])
    platte = smin(platte, streifen, 0.4)
    schlaufe = MX([np.abs(X - Lz * 0.62) - 4.5, np.abs(Y) - 7.5, Z - d - 4.0, -Z])
    tunnel = MX([np.abs(X - Lz * 0.62) - 6, np.abs(Y) - 5.5, Z - d - 2.2, (d + 0.4) - Z])
    platte = smin(platte, smax(schlaufe, -tunnel, 0.3), 0.6)
    v, f, _, _ = measure.marching_cubes(np.maximum(platte, -Z), 0.0, spacing=(h, h, h))
    v += np.array([xs[0], ys[0], zs[0]])
    m = trimesh.Trimesh(v, f, process=True)
    if m.volume < 0: m.invert()
    m = max(m.split(only_watertight=False), key=lambda q: len(q.faces))
    m.vertices[:, 2] -= m.vertices[:, 2].min()
    return m


def vereinfachen(mesh, ziel=900_000):
    import fast_simplification, pymeshfix
    if len(mesh.faces) > ziel:
        v, f = fast_simplification.simplify(mesh.vertices.astype(np.float32), mesh.faces, 1 - ziel / len(mesh.faces), agg=7)
        mesh = trimesh.Trimesh(v, f, process=True)
    mf = pymeshfix.MeshFix(mesh.vertices.astype(np.float64), mesh.faces.astype(np.int32))
    mf.repair(joincomp=False, remove_smallest_components=True)
    mesh = trimesh.Trimesh(mf.points, mf.faces, process=True)
    if mesh.volume < 0:
        mesh.invert()
    return mesh


def druckplatte(teile, abstand=8, platte=256, diagonal=None):
    ergebnis = []
    if diagonal:
        m = teile[0].copy()
        best = (1e9, 0)
        for a in np.radians(np.arange(0, 90.1, 0.5)):
            r = m.vertices[::5, :2] @ np.array([[np.cos(a), -np.sin(a)], [np.sin(a), np.cos(a)]]).T
            e = (r.max(0) - r.min(0)).max()
            if e < best[0]: best = (e, a)
        m.apply_transform(trimesh.transformations.rotation_matrix(best[1], [0, 0, 1]))
        ergebnis = [m] + [t.copy() for t in teile[1:]]
        # Zunge in eine freie Ecke
        for z in ergebnis[1:]:
            z.apply_transform(trimesh.transformations.rotation_matrix(np.radians(-45), [0, 0, 1]))
    else:
        x = 0
        schuhe, zungen = teile[:2], teile[2:]
        for m in schuhe:
            m = m.copy()
            if m.extents[0] > m.extents[1]:
                m.apply_transform(trimesh.transformations.rotation_matrix(np.pi / 2, [0, 0, 1]))
            m.apply_translation([x - m.bounds[0, 0], -m.bounds[0, 1], 0]); x = m.bounds[1, 0] + abstand
            ergebnis.append(m)
        yy = 0
        for z in zungen:                      # Zungen übereinander in einer Spalte rechts
            z = z.copy()
            if z.extents[0] > z.extents[1]:
                z.apply_transform(trimesh.transformations.rotation_matrix(np.pi / 2, [0, 0, 1]))
            z.apply_translation([x - z.bounds[0, 0], yy - z.bounds[0, 1], 0]); yy = z.bounds[1, 1] + abstand
            ergebnis.append(z)
    haupt = trimesh.util.concatenate(ergebnis[:1] if diagonal else ergebnis)
    vs = np.array([platte / 2, platte / 2, 0]) - np.r_[(haupt.bounds[0, :2] + haupt.bounds[1, :2]) / 2, haupt.bounds[0, 2]]
    for m in ergebnis: m.apply_translation(vs)
    if diagonal:   # Zunge in die Ecke mit dem meisten Platz
        sch = ergebnis[0]
        for z in ergebnis[1:]:
            for ecke in ([4, 4], [platte - 4, 4], [4, platte - 4], [platte - 4, platte - 4]):
                zz = z.copy()
                zz.apply_translation(np.r_[np.array(ecke) - (zz.bounds[0, :2] if ecke[0] < 128 and ecke[1] < 128 else
                                     [zz.bounds[1, 0] if ecke[0] > 128 else zz.bounds[0, 0], zz.bounds[1, 1] if ecke[1] > 128 else zz.bounds[0, 1]]), 0])
                # frei? (2D-Box der Zunge gegen die Schuhpunkte)
                b0, b1 = zz.bounds[0, :2] - 3, zz.bounds[1, :2] + 3
                p = sch.vertices[:, :2]
                if not ((p[:, 0] > b0[0]) & (p[:, 0] < b1[0]) & (p[:, 1] > b0[1]) & (p[:, 1] < b1[1])).any() \
                        and (zz.bounds[0, :2] >= 0).all() and (zz.bounds[1, :2] <= platte).all():
                    z.vertices[:] = zz.vertices; break
    alle = trimesh.util.concatenate(ergebnis)
    passt = bool((alle.bounds[0, :2] >= 0).all() and (alle.bounds[1, :2] <= platte).all() and alle.bounds[1, 2] <= platte)
    return alle, passt


def analyse(mesh, P):
    ext = mesh.extents
    xy = mesh.vertices[::5, :2]
    best = (1e9, 0)
    for a in np.radians(np.arange(0, 90.1, 0.5)):
        rx = xy @ np.array([[np.cos(a), -np.sin(a)], [np.sin(a), np.cos(a)]]).T
        e = (rx.max(0) - rx.min(0)).max()
        if e < best[0]: best = (e, round(float(np.degrees(a)), 1))
    n, A = mesh.face_normals, mesh.area_faces
    zmin = mesh.triangles[:, :, 2].min(1)
    ueber = (n[:, 2] < -0.70) & (zmin > P['sohle_oben'] + 3)
    vol = abs(mesh.volume) / 1000
    return dict(eu=P['eu'], masse_mm=[round(float(x), 1) for x in ext], volumen_cm3=round(vol, 1),
                gewicht_tpu90a_g=round(vol * 1.22), diagonal_rahmen_mm=round(float(best[0]), 1),
                ueberhang_oberschuh_cm2=round(float(A[ueber].sum()) / 100, 1), dreiecke=len(mesh.faces),
                wasserdicht=bool(mesh.is_watertight), farbwechsel_mm=P['farbwechsel_mm'],
                oesen_paare=P['oesen'], schnuersenkel_cm=110 if not P['kind'] else 90)


if __name__ == '__main__':
    os.makedirs('ausgabe', exist_ok=True)
    eu = float(sys.argv[1]) if len(sys.argv) > 1 else 30
    m, P = baue(eu)
    m = vereinfachen(m, 600_000 if P['kind'] else 1_000_000)
    zg = zunge(P)
    info = analyse(m, P)
    info['zunge_mm'] = [round(float(x), 1) for x in zg.extents]
    links = m.copy(); links.vertices[:, 1] *= -1; links.invert()
    n = f'ausgabe/strata_eu{int(eu)}'
    m.export(n + '_rechts.stl'); links.export(n + '_links.stl'); zg.export(n + '_zunge.stl')
    zg2 = zg.copy()
    paar, ok = druckplatte([links, m, zg, zg2])
    if ok:
        paar.export(n + '_DRUCK_paar_mit_zungen.3mf'); info['druck'] = 'Paar + 2 Zungen auf einer Platte'
    else:
        alles_ok = True
        for seite, teil in (('links', links), ('rechts', m)):
            platte, passt = druckplatte([teil], diagonal=True)
            platte.export(n + f'_DRUCK_{seite}.3mf'); alles_ok &= passt
        a = zg.copy(); b = zg.copy(); b.apply_translation([0, zg.extents[1] + 10, 0])
        beide = trimesh.util.concatenate([a, b]); beide.apply_translation(np.r_[128 - beide.bounds.mean(0)[:2], -beide.bounds[0, 2]])
        beide.export(n + '_DRUCK_zungen.3mf')
        info['druck'] = 'je Schuh eine Platte (diagonal) + beide Zungen auf einer Platte' + ('' if alles_ok else ' – PASST NICHT!')
    json.dump(info, open(n + '_info.json', 'w'), ensure_ascii=False, indent=2)
    log(json.dumps(info, ensure_ascii=False))

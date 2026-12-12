#!/usr/bin/env python3
"""
IBRA ANDROID — catalog builder.

Scans every public repository of the owner on GitHub, finds the newest release
that carries an Android APK, reads the APK (package name, version, label,
minimum Android, icon) and writes one catalog.json that the IBRA ANDROID app
downloads. Repositories whose releases have no APK are listed as "other"
(Windows / iPhone / Mac programs) so the app can point people to the site.

Per-repo overrides (all optional) live in a file named ibra-android.json at the
root of a repository:
    {
      "name": "اسم التطبيق",
      "description": "وصف قصير",
      "about": "شرح كامل عن التطبيق",
      "icon": "path/in/repo/icon.png" or "https://...",
      "screenshots": ["path/in/repo/shot1.png", "https://..."],
      "category": "ألعاب",
      "hidden": false
    }

Run:  GITHUB_TOKEN=... python build_catalog.py --owner ibrata2 --out catalog
"""
import argparse
import datetime as dt
import io
import json
import os
import re
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

API = "https://api.github.com"
SELF_REPO = "ibra-android"
META_VERSION = 2  # bump to re-read every README
TOKEN = os.environ.get("GITHUB_TOKEN", "")
UA = "ibra-android-catalog"

IMG_EXT = (".png", ".jpg", ".jpeg", ".webp", ".gif")
BADGE_HINTS = ("shields.io", "badge", "badgen", "img.shields", "/workflows/", "actions/workflow")


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def request(url, accept="application/vnd.github+json", raw=False, retries=3):
    headers = {"User-Agent": UA, "Accept": accept}
    if TOKEN and url.startswith(API):
        headers["Authorization"] = "Bearer " + TOKEN
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=120) as r:
                data = r.read()
                return data if raw else json.loads(data.decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code in (404, 409, 451):
                return None
            if e.code in (403, 429, 500, 502, 503) and attempt < retries - 1:
                time.sleep(5 * (attempt + 1))
                continue
            log("HTTP", e.code, url)
            return None
        except Exception as e:  # network hiccup
            if attempt < retries - 1:
                time.sleep(3)
                continue
            log("ERR", e, url)
            return None


def paged(path):
    out, page = [], 1
    while True:
        sep = "&" if "?" in path else "?"
        chunk = request(f"{API}{path}{sep}per_page=100&page={page}")
        if not chunk:
            break
        out.extend(chunk)
        if len(chunk) < 100:
            break
        page += 1
    return out


# ---------------------------------------------------------------- assets ----

ABI_TAGS = [
    ("universal", "universal"),
    ("arm64-v8a", "arm64-v8a"), ("arm64", "arm64-v8a"), ("aarch64", "arm64-v8a"),
    ("armeabi-v7a", "armeabi-v7a"), ("armeabi", "armeabi-v7a"), ("armv7", "armeabi-v7a"),
    ("x86_64", "x86_64"), ("x64", "x86_64"), ("x86", "x86"),
]


def abi_of(name):
    n = name.lower()
    for tag, abi in ABI_TAGS:
        if tag in n:
            return abi
    return "universal"


def apk_score(a):
    n = a["name"].lower()
    s = 0
    if "debug" in n:
        s -= 100
    if "unsigned" in n:
        s -= 50
    if abi_of(n) == "universal":
        s += 20
    return s


def platforms_of(assets):
    p = set()
    for a in assets:
        n = a["name"].lower()
        if n.endswith(".apk") or n.endswith(".aab"):
            p.add("android")
        elif n.endswith((".exe", ".msi", ".msix", ".appx")) or "win" in n:
            p.add("windows")
        elif n.endswith(".ipa"):
            p.add("ios")
        elif n.endswith((".dmg", ".pkg")) or "mac" in n:
            p.add("mac")
        elif n.endswith((".appimage", ".deb", ".rpm")):
            p.add("linux")
    return sorted(p)


# ------------------------------------------------------------------- apk ----

PNG_ICON_PATTERNS = [
    r"res/mipmap-xxxhdpi[^/]*/ic_launcher\.png$",
    r"res/mipmap-xxxhdpi[^/]*/ic_launcher_round\.png$",
    r"res/mipmap-xxhdpi[^/]*/ic_launcher\.png$",
    r"res/mipmap-xxxhdpi[^/]*/[^/]+\.png$",
    r"res/mipmap-xxhdpi[^/]*/[^/]+\.png$",
    r"res/drawable-xxxhdpi[^/]*/(ic_launcher|app_icon|icon|logo)[^/]*\.png$",
    r"res/mipmap-xhdpi[^/]*/ic_launcher\.png$",
    r"res/mipmap-hdpi[^/]*/ic_launcher\.png$",
    r"res/[^/]+/(ic_launcher|app_icon|icon|logo)[^/]*\.(png|webp)$",
]


def read_apk(path):
    """Return package info and the best PNG icon bytes found inside the APK."""
    info = {}
    icon = None
    try:
        from pyaxmlparser import APK
        apk = APK(path)
        info["package"] = apk.package
        try:
            info["versionCode"] = int(apk.version_code or 0)
        except (TypeError, ValueError):
            info["versionCode"] = 0
        info["versionName"] = apk.version_name or ""
        try:
            info["label"] = (apk.application or "").strip()
        except Exception:
            info["label"] = ""
        try:
            info["minSdk"] = int(apk.get_min_sdk_version() or 1)
        except Exception:
            info["minSdk"] = 1
        try:
            p = apk.get_app_icon()
        except Exception:
            p = None
        with zipfile.ZipFile(path) as z:
            names = z.namelist()
            if p and p.lower().endswith((".png", ".webp")) and p in names:
                icon = z.read(p)
            if icon is None:
                for pat in PNG_ICON_PATTERNS:
                    hits = [n for n in names if re.search(pat, n)]
                    if hits:
                        # biggest file is usually the sharpest
                        best = max(hits, key=lambda n: z.getinfo(n).file_size)
                        icon = z.read(best)
                        break
    except Exception as e:
        log("  apk parse failed:", e)
    return info, icon


# ---------------------------------------------------------------- readme ----

def clean_markdown(md):
    md = re.sub(r"<!--.*?-->", "", md, flags=re.S)
    md = re.sub(r"```.*?```", "", md, flags=re.S)
    md = re.sub(r"<[^>]+>", "", md)
    md = re.sub(r"!\[[^\]]*\]\([^)]*\)", "", md)
    md = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", md)
    lines = []
    for line in md.splitlines():
        s = line.strip()
        if not s:
            lines.append("")
            continue
        if s.startswith("|") or set(s) <= set("-=*_|: "):
            continue
        s = re.sub(r"^#{1,6}\s*", "", s)
        s = re.sub(r"^[-*+]\s+", "• ", s)
        s = s.replace("**", "").replace("__", "").replace("`", "")
        lines.append(s)
    text = re.sub(r"\n{3,}", "\n\n", "\n".join(lines)).strip()
    return text


TECH_HEADING = re.compile(
    r"(?im)^#{1,6}\s*.*(build|building|compile|development|developer|contribut|license|requirements|"
    r"setup|project structure|tech stack|ci\b|github actions|signing|download|installation|install|"
    r"البناء|للمطورين|بنية المشروع|الترخيص|التوقيع|التحميل|التنزيل|التنصيب|طريقة التثبيت).*$")
CREDIT_LINE = re.compile(r"(?m)^.*(برمجة وتطوير|تصميم وتطوير|t\.me/|tiktok|تيك توك|ibraprogram\.netlify).*\n?", re.I)


def readme_about(md, title_hint):
    m = TECH_HEADING.search(md)
    if m and m.start() > 0:
        md = md[:m.start()]
    text = CREDIT_LINE.sub("", clean_markdown(md))
    paras = [p.strip() for p in text.split("\n\n") if p.strip()]
    # drop a first paragraph that is only the title
    if paras and len(paras[0]) < 60 and "\n" not in paras[0] and (
            title_hint.lower().replace("-", " ") in paras[0].lower().replace("-", " ")
            or len(paras) > 1 and len(paras[0].split()) <= 4):
        paras = paras[1:]
    out, total = [], 0
    for p in paras:
        if total > 1400:
            break
        if re.search(r"(?i)(build|gradle|npm |pip |clone|license|ترخيص)", p) and total > 200:
            break
        out.append(p)
        total += len(p)
    about = "\n\n".join(out)
    return about[:1600].rstrip()


def readme_images(md, raw_base):
    urls = re.findall(r"!\[[^\]]*\]\(([^)\s]+)", md) + re.findall(r"<img[^>]+src=[\"']([^\"']+)", md)
    out = []
    for u in urls:
        if any(h in u.lower() for h in BADGE_HINTS):
            continue
        if not u.startswith("http"):
            u = urllib.parse.urljoin(raw_base, u.lstrip("./"))
        if "github.com" in u and "/blob/" in u:
            u = u.replace("github.com", "raw.githubusercontent.com").replace("/blob/", "/")
        if u not in out:
            out.append(u)
    return out[:8]


# ------------------------------------------------------------------ tree ----

ICON_FILE = re.compile(r"(?i)(^|/)(icon|app[-_]?icon|logo|ic_launcher)(@\dx)?\.(png|jpg|jpeg|webp)$")
SHOT_DIR = re.compile(r"(?i)(^|/)(screenshots?|screens|preview|images/screens?)/[^/]+\.(png|jpg|jpeg|webp)$")


def tree_assets(full, branch):
    tree = request(f"{API}/repos/{full}/git/trees/{urllib.parse.quote(branch)}?recursive=1")
    paths = [t["path"] for t in (tree or {}).get("tree", []) if t.get("type") == "blob"]
    raw = f"https://raw.githubusercontent.com/{full}/{branch}/"

    def score(p):
        s = 0
        pl = p.lower()
        if "xxxhdpi" in pl:
            s += 50
        elif "xxhdpi" in pl:
            s += 40
        if "/build/" in pl or "node_modules" in pl or "/test" in pl:
            s -= 200
        if "/res/" in pl and "mipmap" not in pl and "drawable" not in pl:
            s -= 10
        if pl.count("/") == 0:
            s += 30  # repo root icon.png
        if "round" in pl or "foreground" in pl or "monochrome" in pl:
            s -= 15
        if "android/app/src/main/res" in pl or "app/src/main/res" in pl:
            s += 5
        return s

    icons = sorted([p for p in paths if ICON_FILE.search(p)], key=score, reverse=True)
    shots = [p for p in paths if SHOT_DIR.search(p) and "node_modules" not in p][:8]
    return {
        "has_override": "ibra-android.json" in paths,
        "icon": raw + urllib.parse.quote(icons[0]) if icons and score(icons[0]) > -100 else None,
        "shots": [raw + urllib.parse.quote(p) for p in shots],
        "raw": raw,
    }


def resolve(u, raw):
    if not u:
        return None
    return u if u.startswith("http") else raw + urllib.parse.quote(u.lstrip("./"))


# ------------------------------------------------------------------ main ----

# ------------------------------------------------------------- tv apps ----
# Apps from other developers listed in tv-apps.json (قسم التلفزيون).
# Each APK is downloaded once to read its real package / version, then
# re-checked weekly so a new version reaches people as an update.

TV_UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36"
TV_RECHECK_OK = 7 * 86400
TV_RECHECK_FAIL = 86400
TV_MAX_DOWNLOADS = 20          # per run, the rest wait for the next hour
TV_MAX_BYTES = 400 * 1024 * 1024
TV_DATE = "2026-12-12T00:00:00Z"


def tv_open(url, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": TV_UA, "Accept": "*/*"})
    return urllib.request.urlopen(req, timeout=timeout)


def tv_resolve(link):
    """Turns a file-host page into a direct APK address."""
    m = re.match(r"https?://pixeldrain\.com/u/([A-Za-z0-9]+)", link)
    if m:
        return f"https://pixeldrain.com/api/file/{m.group(1)}?download"
    if re.match(r"https?://(t\.co|bit\.ly)/", link):
        with tv_open(link, 30) as r:
            link = r.geturl()
    if re.match(r"https?://(www\.)?mediafire\.com/file/", link):
        with tv_open(link, 30) as r:
            page = r.read(800_000).decode("utf-8", "ignore")
        m = re.search(r'https://download\d+\.mediafire\.com/[^"\'\s<>]+', page)
        if not m:
            raise ValueError("mediafire link not found")
        return m.group(0)
    return link


def tv_probe(link):
    """Downloads the APK and reads it. Returns a meta dict."""
    url = tv_resolve(link)
    with tempfile.NamedTemporaryFile(suffix=".apk", delete=False) as tmp:
        path = tmp.name
    try:
        with tv_open(url, 120) as r, open(path, "wb") as f:
            head = r.read(4)
            if head[:2] != b"PK":
                raise ValueError("not an APK (" + (r.headers.get("Content-Type") or "?") + ")")
            f.write(head)
            total = 4
            while True:
                chunk = r.read(1 << 20)
                if not chunk:
                    break
                total += len(chunk)
                if total > TV_MAX_BYTES:
                    raise ValueError("too big")
                f.write(chunk)
        info, _icon = read_apk(path)
        if not info.get("package"):
            raise ValueError("no package")
        direct = url
        return {"ok": True, "url": direct, "size": total, **{k: info.get(k) for k in ("package", "versionCode", "versionName", "minSdk")}}
    finally:
        try:
            os.unlink(path)
        except OSError:
            pass


def tv_apps(out_dir, owner, self_repo, src_root):
    src = os.path.join(src_root, "tv-apps.json")
    if not os.path.exists(src):
        return []
    items = json.load(open(src, encoding="utf-8")).get("apps", [])
    cache_path = os.path.join(out_dir, "tv-meta.json")
    try:
        cache = json.load(open(cache_path, encoding="utf-8"))
    except Exception:
        cache = {}
    now = time.time()
    budget = TV_MAX_DOWNLOADS
    # check the ones never checked first
    order = sorted(range(len(items)), key=lambda i: cache.get((items[i].get("downloads") or [""])[0], {}).get("checked", 0))
    for i in order:
        links = [l for l in items[i].get("downloads") or [] if l.startswith("http")]
        if not links:
            continue
        c = cache.get(links[0], {})
        due = now - c.get("checked", 0) > (TV_RECHECK_OK if c.get("ok") else TV_RECHECK_FAIL)
        if not due or budget <= 0:
            continue
        budget -= 1
        meta = None
        for l in links:  # first link, then the backup ones
            try:
                log("tv:", items[i]["id"], l)
                meta = tv_probe(l)
                meta["from"] = l
                break
            except Exception as e:
                log("  tv probe failed:", e)
        # a failed re-check keeps the last good data so the app doesn't vanish
        if meta is None and c.get("ok"):
            c["checked"] = now
            meta = c
        cache[links[0]] = {**(meta or {"ok": False}), "checked": now}
    json.dump(cache, open(cache_path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    raw = f"https://raw.githubusercontent.com/{owner}/{self_repo}/main/"
    out = []
    for it in items:
        links = [l for l in it.get("downloads") or [] if l.startswith("http")]
        if not links:
            continue
        m = cache.get(links[0], {})
        ok = bool(m.get("ok") and m.get("package"))
        code = (it.get("code") or "").strip()
        desc = it.get("description", "")
        about = desc + (f"\n\n🔑 كود التفعيل: {code}" if code else "")
        logo = it.get("logo") or ""
        if logo and not logo.startswith("http"):
            logo = raw + urllib.parse.quote(logo)
        out.append({
            "repo": "tv-" + it["id"],
            "kind": "android" if ok else "other",
            "tv": True,
            "link": links[0],
            "name": it.get("name") or it["id"],
            "description": desc + (f" — كود التفعيل: {code}" if code else ""),
            "about": about,
            "category": "التلفزيون • " + (it.get("category") or ""),
            "version": it.get("version") or "",
            "versionName": (m.get("versionName") or it.get("version") or "") if ok else (it.get("version") or ""),
            "versionCode": int(m.get("versionCode") or 0) if ok else 0,
            "package": m.get("package") if ok else None,
            "minSdk": int(m.get("minSdk") or 1) if ok else 1,
            "size": int(m.get("size") or 0) if ok else 0,
            "icon": logo or None,
            "screenshots": [],
            "releaseNotes": "",
            "releasedAt": TV_DATE,
            "platforms": ["android"],
            "apks": [{"name": it["id"] + ".apk", "url": m["url"], "size": int(m.get("size") or 0), "abi": "universal"}] if ok else [],
            "self": False,
        })
    log(f"tv: {sum(a['kind'] == 'android' for a in out)} installable, {sum(a['kind'] != 'android' for a in out)} open in browser")
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--owner", default="ibrata2")
    ap.add_argument("--out", default="catalog")
    ap.add_argument("--self-repo", default=SELF_REPO)
    ap.add_argument("--only", default="", help="comma separated repo names (testing)")
    args = ap.parse_args()

    out_dir = args.out
    os.makedirs(os.path.join(out_dir, "icons"), exist_ok=True)
    prev = {}
    prev_path = os.path.join(out_dir, "catalog.json")
    if os.path.exists(prev_path):
        try:
            for a in json.load(open(prev_path, encoding="utf-8")).get("apps", []):
                prev[a["repo"]] = a
        except Exception:
            pass

    repos = paged(f"/users/{args.owner}/repos?type=owner&sort=pushed")
    only = {x.strip().lower() for x in args.only.split(",") if x.strip()}
    apps = []
    for r in repos:
        name = r["name"]
        if only and name.lower() not in only:
            continue
        if r.get("private") or r.get("fork") or r.get("archived") or r.get("disabled"):
            continue
        full = r["full_name"]
        log("•", full)
        releases = request(f"{API}/repos/{full}/releases?per_page=15") or []
        releases = [x for x in releases if not x.get("draft")]
        if not releases:
            continue
        stable = [x for x in releases if not x.get("prerelease")] or releases
        rel = next((x for x in stable if any(a["name"].lower().endswith(".apk") for a in x["assets"])), None)
        kind = "android" if rel else "other"
        if not rel:
            rel = next((x for x in stable if x["assets"]), None)
            if not rel:
                continue

        old = prev.get(name, {})
        entry = {
            "repo": name,
            "kind": kind,
            "name": r["name"].replace("-", " ").replace("_", " ").upper(),
            "description": (r.get("description") or "").strip(),
            "about": "",
            "category": "",
            "homepage": r.get("homepage") or "",
            "pushedAt": r.get("pushed_at"),
            "version": rel.get("tag_name") or rel.get("name") or "",
            "releaseName": rel.get("name") or "",
            "releaseNotes": clean_markdown(rel.get("body") or "")[:3000],
            "releasedAt": rel.get("published_at") or rel.get("created_at"),
            "platforms": platforms_of(rel["assets"]),
            "icon": None,
            "screenshots": [],
            "self": name.lower() == args.self_repo.lower(),
        }

        # --- descriptive data (cached until the repo is pushed again)
        if old.get("pushedAt") == r.get("pushed_at") and (old.get("_meta") or {}).get("v") == META_VERSION:
            meta = old["_meta"]
        else:
            branch = r.get("default_branch") or "main"
            t = tree_assets(full, branch)
            meta = {"v": META_VERSION, "treeIcon": t["icon"], "shots": t["shots"], "about": "", "override": {}}
            md = request(f"{API}/repos/{full}/readme", accept="application/vnd.github.raw", raw=True)
            if md:
                md = md.decode("utf-8", "replace")
                meta["about"] = readme_about(md, name)
                if not meta["shots"]:
                    meta["shots"] = readme_images(md, t["raw"])
            if t["has_override"]:
                o = request(t["raw"] + "ibra-android.json", accept="*/*", raw=True)
                try:
                    meta["override"] = json.loads(o.decode("utf-8-sig")) if o else {}
                except Exception as e:
                    log("  bad ibra-android.json:", e)
            meta["raw"] = t["raw"]
        entry["_meta"] = meta
        ov = meta.get("override") or {}
        if ov.get("hidden"):
            continue
        entry["about"] = meta.get("about") or ""
        shots = [resolve(u, meta.get("raw", "")) for u in (ov.get("screenshots") or meta.get("shots") or [])]
        entry["screenshots"] = [u for u in shots if u and u.lower().split("?")[0].endswith(IMG_EXT)][:8]

        # --- android payload
        if kind == "android":
            apks = [a for a in rel["assets"] if a["name"].lower().endswith(".apk")]
            apks.sort(key=apk_score, reverse=True)
            primary = apks[0]
            entry["apks"] = [{
                "name": a["name"], "url": a["browser_download_url"], "size": a["size"],
                "abi": abi_of(a["name"]), "id": a["id"],
            } for a in apks]
            entry["size"] = primary["size"]
            if old.get("_apkId") == primary["id"] and old.get("package"):
                for k in ("package", "versionCode", "versionName", "label", "minSdk"):
                    entry[k] = old.get(k)
                entry["_apkIcon"] = old.get("_apkIcon")
            else:
                log("  downloading", primary["name"], primary["size"] // 1024, "KB")
                data = request(primary["browser_download_url"], accept="application/octet-stream", raw=True)
                if not data:
                    log("  download failed — skipping")
                    continue
                with tempfile.NamedTemporaryFile(suffix=".apk", delete=False) as f:
                    f.write(data)
                    tmp = f.name
                info, icon = read_apk(tmp)
                os.unlink(tmp)
                if not info.get("package"):
                    log("  not a readable apk — skipping")
                    continue
                entry.update({k: info.get(k) for k in ("package", "versionCode", "versionName", "label", "minSdk")})
                entry["_apkIcon"] = None
                if icon:
                    ext = ".webp" if icon[:4] == b"RIFF" else ".png"
                    fn = f"icons/{name}{ext}"
                    with open(os.path.join(out_dir, fn), "wb") as f:
                        f.write(icon)
                    entry["_apkIcon"] = fn
            entry["_apkId"] = primary["id"]
            if entry.get("label") and not re.fullmatch(r"(?i)app|@.*", entry["label"]):
                entry["name"] = entry["label"]

        # --- final name / text / icon (override wins)
        entry["name"] = ov.get("name") or entry["name"]
        entry["description"] = ov.get("description") or entry["description"]
        entry["about"] = ov.get("about") or entry["about"] or entry["description"]
        if not entry["description"] and entry["about"]:
            first = entry["about"].strip().split("\n")[0].lstrip("• ").strip()
            entry["description"] = first if len(first) <= 140 else first[:137].rsplit(" ", 1)[0] + "…"
        entry["category"] = ov.get("category") or ("ألعاب" if re.search(r"(?i)game|لعبة", (entry["description"] + name)) else "")
        icon_url = resolve(ov.get("icon"), meta.get("raw", ""))
        if not icon_url and entry.get("_apkIcon"):
            icon_url = f"https://raw.githubusercontent.com/{args.owner}/{args.self_repo}/catalog/{entry['_apkIcon']}?v={entry.get('_apkId')}"
        entry["icon"] = icon_url or meta.get("treeIcon")
        apps.append(entry)

    try:
        apps.extend(tv_apps(out_dir, args.owner, args.self_repo,
                            os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
    except Exception as e:
        log("tv apps skipped:", e)
    apps.sort(key=lambda a: (not a.get("self"), a.get("tv", False), a["kind"] != "android", -(dt.datetime.fromisoformat(
        (a.get("releasedAt") or "1970-01-01T00:00:00Z").replace("Z", "+00:00")).timestamp())))
    generated = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    if os.path.exists(prev_path):
        try:
            old_cat = json.load(open(prev_path, encoding="utf-8"))
            if old_cat.get("apps") == json.loads(json.dumps(apps, ensure_ascii=False)):
                generated = old_cat.get("generatedAt", generated)  # nothing changed → no new commit
        except Exception:
            pass
    catalog = {
        "schema": 1,
        "owner": args.owner,
        "site": "https://ibraprogram.netlify.app/",
        "generatedAt": generated,
        "apps": apps,
    }
    with open(prev_path, "w", encoding="utf-8") as f:
        json.dump(catalog, f, ensure_ascii=False, indent=1)
    used = {a.get("_apkIcon") for a in apps}
    for fn in os.listdir(os.path.join(out_dir, "icons")):
        if f"icons/{fn}" not in used:
            os.unlink(os.path.join(out_dir, "icons", fn))
    log(f"done: {sum(a['kind'] == 'android' for a in apps)} android apps, "
        f"{sum(a['kind'] != 'android' for a in apps)} other programs")


if __name__ == "__main__":
    main()

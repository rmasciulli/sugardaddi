#!/usr/bin/env python3
"""
build_reference.py - builds SugarDaddi's reference tables (brands, OFF
categories, Ciqual foods) from their official sources.

See claude/reference-data-strategy.md (project docs). Python 3.8+, standard
library only. Run it from the repository root:

    python3 tools/reference/build_reference.py --download [--wikidata]

--download fetches OFF's taxonomy files (raw.githubusercontent.com) and the
Ciqual food list (zenodo.org, the same pinned record as the app: version and
record id read from CiqualConstants.java). Local files instead:

    python3 tools/reference/build_reference.py \\
        --off-taxonomies /path/to/openfoodfacts-server/taxonomies \\
        --ciqual-alim /path/to/alim_2025_11_03.xml

--ciqual-alim is the food list (alim_<version>.xml, about 3,500 <ALIM>
entries), not the groups file bundled in the app (alim_grp_<version>.xml).

WRITES
    app/src/main/assets/reference/brands.tsv        shipped with the app
    app/src/main/assets/reference/off_categories.tsv
    app/src/main/assets/reference/ciqual_foods.tsv
    tools/reference/brand_review.tsv                 for Romain, not shipped

READS
    tools/reference/brand_corrections.tsv           Romain's decisions

IDS: every brand and category id is computed exactly like Open Food Facts
does (ProductOpener::Store::get_string_id_for_lang, ported below), so the ids
match the tags OFF and search-a-licious send ("xx:nestle",
"en:instant-mix-of-chicory-and-coffee-powder"), and any spelling of a brand
("Nestlé®", "NESTLE", "nestle™") gives the same id.

Nothing here is a nutrient value: these tables name and classify, never fill.
"""

import argparse
import csv
import datetime
import io
import json
import os
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

OFF_RAW = "https://raw.githubusercontent.com/openfoodfacts/openfoodfacts-server/main/taxonomies/"
WIKIDATA_SPARQL = "https://query.wikidata.org/sparql"

ASSETS = os.path.join("app", "src", "main", "assets", "reference")
TOOLS = os.path.join("tools", "reference")


# =============================================================================
# OFF ids (port of get_string_id_for_lang, openfoodfacts-server, Store.pm,
# with Config_off.pm's normalization: unaccent + lowercase for xx, en, fr,
# ca, es, it, nl, pt, ro, sk; lowercase only otherwise)
# =============================================================================

UNACCENT_LANGS = {"xx", "en", "fr", "ca", "es", "it", "nl", "pt", "ro", "sk"}
UNACCENT_FROM = "àáâãäåçèéêëìíîïñòóôõöùúûüýÿ" + "ășțşţ"
UNACCENT_TO = "aaaaaaceeeeiiiinooooouuuuyy" + "astst"
UNACCENT_TABLE = str.maketrans(UNACCENT_FROM, UNACCENT_TO)
# The characters OFF turns into "-" (same list as Store.pm)
SPECIAL = set(" \t!\"#$%&'()*+,/:;<=>?@[\\]^_`{|}~¡¢£¤¥¦§¨©ª«¬®¯°±²³´µ¶·¸¹º»¼⅓½⅔¾¿×ˆ˜"
              "–—‘’‚“”„†‡•…"
              "‰‹›€™")


def off_id(lang, text):
    """The id OFF gives `text` in `lang` (without the "lang:" prefix)."""
    if text is None:
        return ""
    s = unicodedata.normalize("NFC", text)
    s = s.replace("ẞ", "ß")
    s = "".join(c for c in s if not 0xD800 <= ord(c) <= 0xDFFF)
    s = s.lower().replace(".", "-")
    if lang in UNACCENT_LANGS:
        s = s.translate(UNACCENT_TABLE)
        s = s.replace("œ", "oe").replace("æ", "ae").replace("ß", "ss")
    s = "".join("-" if (ord(c) < 32 or c == "​") else c for c in s)
    s = re.sub(r"&(quot|lt|gt);", "-", s)
    s = "".join("-" if c in SPECIAL or c.isspace() else c for c in s)
    s = re.sub(r"-+", "-", s)
    return s.strip("-") if s not in ("-", "") else ""


# =============================================================================
# Taxonomy files
# =============================================================================

ENTRY_LINE = re.compile(r"^([a-z]{2,3}(?:_[a-z]{2})?):\s*(.*)$")
PROPERTY_LINE = re.compile(r"^([a-z0-9_]+):([a-z]{2,3}):\s*(.*)$")
PARENT_LINE = re.compile(r"^<\s*([a-z]{2,3}):\s*(.*)$")


def read_taxonomy(text):
    """
    Entries of an OFF taxonomy file: list of dicts with
    names {lang: [synonyms]}, parents [(lang, name)], props {key: {lang: value}}.
    Global "synonyms:" / "stopwords:" blocks are skipped.
    """
    entries = []
    for block in re.split(r"\n\s*\n", text.replace("\r\n", "\n")):
        names, parents, props = {}, [], {}
        first_lang = None
        for raw in block.split("\n"):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            if line.startswith("synonyms:") or line.startswith("stopwords:"):
                names = {}
                break
            m = PARENT_LINE.match(line)
            if m:
                parents.append((m.group(1), m.group(2).strip()))
                continue
            m = PROPERTY_LINE.match(line)
            if m:
                props.setdefault(m.group(1), {})[m.group(2)] = m.group(3).strip()
                continue
            m = ENTRY_LINE.match(line)
            if m:
                lang = m.group(1)
                synonyms = [s.strip() for s in m.group(2).split(",") if s.strip()]
                if synonyms:
                    names.setdefault(lang, []).extend(synonyms)
                    if first_lang is None:
                        first_lang = lang
        if names and first_lang:
            entries.append({"lang": first_lang, "names": names,
                            "parents": parents, "props": props})
    return entries


def entry_id(entry):
    lang = entry["lang"]
    return lang + ":" + off_id(lang, entry["names"][lang][0])


# =============================================================================
# Brands
# =============================================================================

def letters(text):
    return [c for c in text if unicodedata.category(c).startswith("L")]


def is_latin(c):
    try:
        return unicodedata.name(c).startswith("LATIN")
    except ValueError:
        return False


def brand_flags(name):
    """Why a brand's main name deserves a human look (empty: looks fine)."""
    flags = []
    ls = letters(name)
    cased = [c for c in ls if c.lower() != c.upper()]   # scripts with upper / lower case
    if len(cased) > 3 and all(c.isupper() for c in cased):
        flags.append("ALL_CAPS")
    if cased and not any(c.isupper() for c in cased):
        flags.append("ALL_LOWER")
    if name and (not name[0].isalnum() or not (name[-1].isalnum() or name[-1] in ".!)")):
        flags.append("EDGE_PUNCTUATION")
    if any(c in name for c in "®™©"):
        flags.append("TRADEMARK_SIGN")
    if "  " in name or name != name.strip():
        flags.append("SPACES")
    if any(not is_latin(c) for c in ls):
        flags.append("NON_LATIN")
    return flags


def read_corrections(path):
    """name -> (action, value, note). Actions: keep, rename, drop, shared."""
    corrections = {}
    if not os.path.exists(path):
        return corrections
    with open(path, encoding="utf-8", newline="") as f:
        for row in csv.reader((l for l in f if not l.startswith("#")), delimiter="\t"):
            if len(row) < 2 or row[0] == "name":
                continue
            action = row[1].strip().lower()
            if action not in ("keep", "rename", "drop", "shared"):
                sys.exit(f"brand_corrections.tsv: unknown action '{row[1]}' for '{row[0]}'")
            value = row[2].strip() if len(row) > 2 else ""
            note = row[3].strip() if len(row) > 3 else ""
            if action == "rename" and not value:
                sys.exit(f"brand_corrections.tsv: 'rename' without a new name for '{row[0]}'")
            corrections[row[0].strip()] = (action, value, note)
    return corrections


WIKIDATA_BATCH = 100       # ids per query (POST, so no URL length limit)
WIKIDATA_ATTEMPTS = 4      # per batch, waiting 10, 30, then 90 s (or Retry-After)


def wikidata_query(query):
    """One SPARQL query, sent as POST, retried on 429 and 5xx (the public
    endpoint answers 502 / 503 / 504 when busy). None when every attempt failed."""
    body = urllib.parse.urlencode({"query": query, "format": "json"}).encode("utf-8")
    wait = 10
    for attempt in range(1, WIKIDATA_ATTEMPTS + 1):
        req = urllib.request.Request(WIKIDATA_SPARQL, data=body, headers={
            "User-Agent": "SugarDaddi-reference-builder/1.0 (https://github.com/rmasciulli/sugardaddi; brand spelling review)",
            "Accept": "application/sparql-results+json",
            "Content-Type": "application/x-www-form-urlencoded"})
        try:
            with urllib.request.urlopen(req, timeout=90) as resp:
                return json.load(resp)
        except urllib.error.HTTPError as e:
            if e.code != 429 and e.code < 500:
                raise                          # a real error in the query: stop
            retry_after = e.headers.get("Retry-After", "")
            delay = int(retry_after) if retry_after.isdigit() else wait
            reason = f"HTTP {e.code}"
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            delay, reason = wait, str(getattr(e, "reason", e))
        if attempt == WIKIDATA_ATTEMPTS:
            print(f"  wikidata: {reason}, giving up on this batch")
            return None
        print(f"  wikidata: {reason}, retrying in {delay} s ({attempt}/{WIKIDATA_ATTEMPTS - 1})")
        time.sleep(delay)
        wait *= 3
    return None


def wikidata_labels(qids):
    """Q id -> label (fr, else en, else mul). A batch that keeps failing is
    skipped with a warning: its brands are simply not compared (the Wikidata
    check is an aid to the review, not a source of names)."""
    labels = {}
    qids = sorted(set(qids))
    skipped = 0
    for i in range(0, len(qids), WIKIDATA_BATCH):
        chunk = qids[i:i + WIKIDATA_BATCH]
        query = ("SELECT ?item ?fr ?en ?mul WHERE { VALUES ?item { %s } "
                 "OPTIONAL { ?item rdfs:label ?fr FILTER(LANG(?fr) = 'fr') } "
                 "OPTIONAL { ?item rdfs:label ?en FILTER(LANG(?en) = 'en') } "
                 "OPTIONAL { ?item rdfs:label ?mul FILTER(LANG(?mul) = 'mul') } }"
                 % " ".join("wd:" + q for q in chunk))
        data = wikidata_query(query)
        if data is None:
            skipped += len(chunk)
        else:
            for b in data["results"]["bindings"]:
                q = b["item"]["value"].rsplit("/", 1)[-1]
                for lang in ("fr", "en", "mul"):
                    if lang in b:
                        labels.setdefault(q, b[lang]["value"])
                        break
        print(f"  wikidata: {min(i + WIKIDATA_BATCH, len(qids))}/{len(qids)}")
        time.sleep(1)                          # be gentle with the public endpoint
    if skipped:
        print(f"  wikidata: WARNING, {skipped} ids not compared (run again later "
              "to complete the review list)")
    return labels


TRADEMARK_SIGNS = re.compile("[®™©]")


def strict_key(text):
    """The brand as typed, compared loosely on case and spaces only: NFC,
    trademark signs removed, lower case, runs of spaces as one, ends trimmed.
    "+", accents and every other sign are kept, so "Bio+" and "Bio", or "RÅ"
    and "RA", stay apart although OFF gives them the same id. The app
    computes the same key on the product API's brand text (step 3)."""
    s = TRADEMARK_SIGNS.sub("", unicodedata.normalize("NFC", text or ""))
    return re.sub(r"\s+", " ", s.lower()).strip()


def build_brands(text, corrections, use_wikidata):
    """Rows: id, name, main_id, wikidata, default, strict.

    Usually one brand per id. Where OFF gives several brands the same id
    (only "+", an accent... apart: Bio / Bio+, RA / RÅ), the corrections
    choose one default (keep or rename: shown when only the id is known, on
    search-a-licious) and mark the others "shared": they stay in the table and
    are shown when the brand text typed on the product matches their strict
    key. For those ids, "strict" holds each brand's strict key; it is empty
    everywhere else."""
    entries = [e for e in read_taxonomy(text) if e["lang"] == "xx"]
    by_id = {}          # id -> set of main names claiming it
    rows = []           # (main name, wikidata, synonyms)
    for e in entries:
        synonyms = e["names"]["xx"]
        wikidata = e["props"].get("wikidata", {}).get("en", "")
        rows.append((synonyms[0], wikidata, synonyms))
        for s in synonyms:
            sid = off_id("xx", s)
            if sid:
                by_id.setdefault(sid, set()).add(synonyms[0])

    labels = {}
    if use_wikidata:
        labels = wikidata_labels([w for _, w, _ in rows if w])

    table, review = [], []
    shipped = {}        # id -> {main name: (action, strict key of the spelling)}
    for main, wikidata, synonyms in rows:
        action, value, note = corrections.get(main, (None, "", ""))
        if action == "drop":
            continue
        shown = value if action == "rename" else main
        flags = [] if action else brand_flags(main)
        colliding = sorted({other for s in synonyms for other in by_id.get(off_id("xx", s), ())
                            if other != main})
        if colliding and not action:
            flags.append("COLLISION:" + "|".join(colliding))
        label = labels.get(wikidata, "")
        if label and label != shown and not action:
            flags.append("WIKIDATA_DIFFERS")
        if flags:
            review.append([main, "xx:" + off_id("xx", main), " ".join(flags),
                           wikidata, label, ", ".join(synonyms[1:])])
        if colliding and not action:
            continue    # not shipped until decided: an id would point to two brands
        main_id = "xx:" + off_id("xx", main)
        seen = set()
        for s in [shown] + synonyms:
            sid = off_id("xx", s)
            if sid and sid not in seen:
                seen.add(sid)
                table.append(["xx:" + sid, shown, main_id, wikidata, main])
                shipped.setdefault(sid, {}).setdefault(main, (action, strict_key(s)))

    # An id shared by several brands: exactly one default, and strict keys
    # that tell the brands apart. Otherwise the app's lookup is ambiguous.
    errors = []
    for sid, brands in sorted(shipped.items()):
        if len(brands) == 1:
            continue
        names = " / ".join(sorted(brands))
        defaults = [m for m, (a, _) in brands.items() if a != "shared"]
        if len(defaults) != 1:
            errors.append(f"  xx:{sid}: {names}: {len(defaults)} default(s), need exactly one "
                          "(keep or rename one, mark the others shared, or drop them)")
        keys = [k for _, k in brands.values()]
        if len(set(keys)) != len(keys):
            errors.append(f"  xx:{sid}: {names}: same spelling apart from case or spaces, "
                          "'shared' cannot tell them apart (drop or rename one)")
    for main, (action, _, _) in sorted(corrections.items()):
        if action == "shared" and not any(len(b) > 1 and main in b for b in shipped.values()):
            errors.append(f"  {main}: 'shared' but no other brand has its id (use keep)")
    if errors:
        sys.exit("brand_corrections.tsv:\n" + "\n".join(errors))

    out = []
    for sid, shown, main_id, wikidata, main in table:
        brands = shipped[sid[3:]]
        if len(brands) == 1:
            out.append([sid, shown, main_id, wikidata, "1", ""])
        else:
            action, key = brands[main]
            out.append([sid, shown, main_id, wikidata,
                        "0" if action == "shared" else "1", key])
    return out, review, len(rows)


# =============================================================================
# Categories
# =============================================================================

def build_categories(text):
    entries = read_taxonomy(text)
    # Any name in any language -> canonical id (parents may use a synonym)
    canonical = {}
    for e in entries:
        cid = entry_id(e)
        for lang, synonyms in e["names"].items():
            for s in synonyms:
                canonical.setdefault(lang + ":" + off_id(lang, s), cid)
    table = []
    for e in entries:
        cid = entry_id(e)
        parents = []
        for lang, name in e["parents"]:
            pid = canonical.get(lang + ":" + off_id(lang, name))
            if pid and pid not in parents:
                parents.append(pid)
        name_en = (e["names"].get("en") or [""])[0]
        name_fr = (e["names"].get("fr") or [""])[0]
        ciqual = e["props"].get("ciqual_food_code", {}).get("en", "")
        table.append([cid, ",".join(parents), name_en, name_fr, ciqual])
    return table


# =============================================================================
# Ciqual
# =============================================================================

def build_ciqual(data):
    """data: the bytes of alim_<version>.xml."""
    root = ET.fromstring(data)
    if not root.findall("ALIM"):
        sys.exit("error: no <ALIM> entry in the Ciqual file. --ciqual-alim needs the food "
                 "list alim_<version>.xml, not alim_grp_<version>.xml (groups).")
    table = []
    for alim in root.findall("ALIM"):
        def get(tag):
            return (alim.findtext(tag) or "").strip()
        table.append([get("alim_code"), get("alim_nom_fr"), get("alim_nom_eng"),
                      get("alim_grp_code"), get("alim_ssgrp_code"), get("alim_ssssgrp_code")])
    table.sort(key=lambda r: int(r[0]) if r[0].isdigit() else 0)
    return table


# =============================================================================
# Output
# =============================================================================

def clean_cell(value):
    return value.replace("\t", " ").replace("\n", " ").replace("\r", " ")


def write_tsv(path, header_comments, columns, rows):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        for c in header_comments:
            f.write("# " + c + "\n")
        f.write("\t".join(columns) + "\n")
        for r in rows:
            f.write("\t".join(clean_cell(v) for v in r) + "\n")
    print(f"wrote {path} ({len(rows)} rows, {os.path.getsize(path) // 1024} KB)")


def read_source(args, relative):
    if args.download:
        url = OFF_RAW + relative
        print("downloading " + url)
        with urllib.request.urlopen(url, timeout=120) as resp:
            return resp.read().decode("utf-8")
    with open(os.path.join(args.off_taxonomies, relative), encoding="utf-8") as f:
        return f.read()


CIQUAL_CONSTANTS = os.path.join("app", "src", "main", "java", "li", "masciul", "sugardaddi",
                                "data", "sources", "ciqual", "CiqualConstants.java")


def ciqual_source(args):
    """(file name, bytes) of the Ciqual food list: the given file, or the app's
    pinned Zenodo record (DATASET_VERSION, ZENODO_RECORD_ID)."""
    if args.ciqual_alim:
        with open(args.ciqual_alim, "rb") as f:
            return os.path.basename(args.ciqual_alim), f.read()
    with open(CIQUAL_CONSTANTS, encoding="utf-8") as f:
        java = f.read()
    version = re.search(r'DATASET_VERSION\s*=\s*"([^"]+)"', java).group(1)
    record = re.search(r'ZENODO_RECORD_ID\s*=\s*"([^"]+)"', java).group(1)
    name = f"alim_{version}.xml"
    url = f"https://zenodo.org/api/records/{record}/files/{name}/content"
    print("downloading " + url)
    with urllib.request.urlopen(url, timeout=120) as resp:
        return f"{name} (Zenodo record {record})", resp.read()


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    src = p.add_mutually_exclusive_group(required=True)
    src.add_argument("--off-taxonomies", help="folder with brands.txt and food/categories.txt")
    src.add_argument("--download", action="store_true", help="download them from GitHub (main)")
    p.add_argument("--ciqual-alim", help="Ciqual food list alim_<version>.xml "
                   "(default with --download: the app's Zenodo record)")
    p.add_argument("--wikidata", action="store_true", help="compare brand names with Wikidata labels")
    args = p.parse_args()
    if not args.ciqual_alim and not args.download:
        p.error("--ciqual-alim is required with --off-taxonomies")
    if not os.path.isfile(CIQUAL_CONSTANTS):
        p.error("run it from the repository root")
    ciqual_file, ciqual_data = ciqual_source(args)
    ciqual = build_ciqual(ciqual_data)

    today = datetime.date.today().isoformat()
    source = "openfoodfacts-server main (GitHub)" if args.download else args.off_taxonomies
    off_note = [f"Generated {today} by tools/reference/build_reference.py",
                f"Source: Open Food Facts taxonomies, {source}. Data: Open Food Facts, ODbL."]

    corrections = read_corrections(os.path.join(TOOLS, "brand_corrections.tsv"))
    brands, review, count = build_brands(read_source(args, "brands.txt"), corrections, args.wikidata)
    write_tsv(os.path.join(ASSETS, "brands.tsv"),
              off_note + ["One row per id and brand (main name and synonyms); name = spelling to show.",
                          "default: 1 = shown when only the id is known. An id with several brands",
                          "(Bio / Bio+) has one default; strict (filled only there) picks a brand",
                          "from the typed text: lower case, spaces collapsed, ® ™ © removed."],
              ["id", "name", "main_id", "wikidata", "default", "strict"], brands)
    write_tsv(os.path.join(TOOLS, "brand_review.tsv"),
              [f"Brands to look at ({len(review)} of {count}), generated {today}.",
               "Decide in brand_corrections.tsv: name<TAB>keep|rename|drop|shared<TAB>new name<TAB>note",
               "COLLISION rows are not shipped until one side is decided."],
              ["name", "id", "flags", "wikidata", "wikidata_label", "synonyms"], review)

    categories = build_categories(read_source(args, "food/categories.txt"))
    write_tsv(os.path.join(ASSETS, "off_categories.tsv"),
              off_note + ["parents: comma-separated ids; ciqual: Ciqual food code (alim_code)."],
              ["id", "parents", "name_en", "name_fr", "ciqual"], categories)

    write_tsv(os.path.join(ASSETS, "ciqual_foods.tsv"),
              [f"Generated {today} by tools/reference/build_reference.py",
               f"Source: ANSES Ciqual, {ciqual_file}."],
              ["code", "name_fr", "name_en", "grp", "ssgrp", "ssssgrp"], ciqual)


if __name__ == "__main__":
    main()

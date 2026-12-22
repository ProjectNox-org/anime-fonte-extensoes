import html
import sys
import json
import os
from pathlib import Path
import shutil
import re

sys.dont_write_bytecode = True


REMOTE_REPO: Path = Path.cwd()
LOCAL_REPO: Path = REMOTE_REPO.parent.joinpath(sys.argv[2])

to_delete: list[str] = json.loads(sys.argv[1])
TORRENT_CONFIG = re.compile(
    r"(?m)^[ \t]*torrent[ \t]*=[ \t]*true(?:[ \t]*(?://.*|#.*))?[ \t]*$"
)


def pkg_to_module(pkg: str) -> str:
    return pkg.replace("eu.kanade.tachiyomi.animeextension.", "")


def get_existing_modules() -> set[str] | None:
    modules = set()
    # sys.argv[2] contains the ref_name and 'repo', e.g., 'main/repo' or 'work/branch/repo'
    branch_dir_name = sys.argv[2].removesuffix("/repo") if sys.argv[2].endswith("/repo") else sys.argv[2].split('/')[0]
    src_dir = REMOTE_REPO.parent.joinpath(branch_dir_name, "src")

    if not src_dir.is_dir():
        print(f"WARNING: Source directory {src_dir} not found; skipping stale module pruning.")
        return None

    for lang_dir in src_dir.iterdir():
        if not lang_dir.is_dir():
            continue
        for ext_dir in lang_dir.iterdir():
            if ext_dir.is_dir():
                modules.add(f"{lang_dir.name}.{ext_dir.name}")

    return modules


def get_torrent_modules() -> set[str] | None:
    branch_dir_name = sys.argv[2].removesuffix("/repo") if sys.argv[2].endswith("/repo") else sys.argv[2].split('/')[0]
    src_dir = REMOTE_REPO.parent.joinpath(branch_dir_name, "src")
    if not src_dir.is_dir():
        return None

    modules = set()
    for lang_dir in src_dir.iterdir():
        if not lang_dir.is_dir():
            continue
        for ext_dir in lang_dir.iterdir():
            config = ext_dir / "build.gradle.kts"
            if config.is_file() and TORRENT_CONFIG.search(config.read_text(encoding="utf-8")):
                modules.add(f"{lang_dir.name}.{ext_dir.name}")

    return modules


_EXT_NAME_DOUBLE_RE = re.compile(r'(?m)^[ \t]*(?:name|extName)[ \t]*=[ \t]*"((?:\\.|[^"\\])*)"[ \t]*(?://.*)?$')
_EXT_NAME_SINGLE_RE = re.compile(r"(?m)^[ \t]*(?:name|extName)[ \t]*=[ \t]*'((?:\\.|[^'\\])*)'[ \t]*(?://.*)?$")
_CW_DSL_RE = re.compile(r"\bcontentWarning\s*=\s*ContentWarning\.(SAFE|MIXED|NSFW)\b")
_IS_NSFW_LEGACY_RE = re.compile(r"(?m)^[ \t]*isNsfw[ \t]*=[ \t]*(true|false)\b")


def get_source_metadata() -> dict[str, dict[str, str]]:
    """Read declared extension names and ContentWarning (SAFE/MIXED/NSFW) from source build files."""
    branch_dir_name = sys.argv[2].removesuffix("/repo") if sys.argv[2].endswith("/repo") else sys.argv[2].split('/')[0]
    src_dir = REMOTE_REPO.parent.joinpath(branch_dir_name, "src")
    metadata: dict[str, dict[str, str]] = {}
    if not src_dir.is_dir():
        return metadata

    for lang_dir in src_dir.iterdir():
        if not lang_dir.is_dir():
            continue
        for ext_dir in lang_dir.iterdir():
            if not ext_dir.is_dir():
                continue
            config = ext_dir / "build.gradle.kts"
            is_kts = config.is_file()
            if not is_kts:
                config = ext_dir / "build.gradle"
            if not config.is_file():
                continue

            text = config.read_text(encoding="utf-8", errors="ignore")
            entry: dict[str, str] = {}

            name_match = _EXT_NAME_DOUBLE_RE.search(text) or _EXT_NAME_SINGLE_RE.search(text)
            if name_match:
                raw_name = (
                    name_match.group(1)
                    .replace("\\'", "'")
                    .replace('\\"', '"')
                    .replace("\\\\", "\\")
                )
                if raw_name:
                    entry["name"] = f"Aniyomi: {raw_name}"

            cw_match = _CW_DSL_RE.search(text)
            if cw_match:
                entry["contentWarning"] = cw_match.group(1)
            else:
                nsfw_match = _IS_NSFW_LEGACY_RE.search(text)
                if nsfw_match:
                    entry["contentWarning"] = "NSFW" if nsfw_match.group(1) == "true" else "SAFE"
                elif is_kts:
                    entry["contentWarning"] = "SAFE"

            if entry:
                metadata[f"{lang_dir.name}.{ext_dir.name}"] = entry

    return metadata


existing_modules = get_existing_modules()
torrent_modules = get_torrent_modules()
source_metadata = get_source_metadata()

# Load indexes
with REMOTE_REPO.joinpath("index.json").open() as remote_index_file:
    remote_index = json.load(remote_index_file)

with LOCAL_REPO.joinpath("index.min.json").open() as local_index_file:
    local_index = json.load(local_index_file)

remote_modules = {pkg_to_module(item["pkg"]) for item in remote_index}
remote_by_pkg = {item["pkg"]: item for item in remote_index}

skipped_downgrades = set()
filtered_local_index = []

for item in local_index:
    remote_item = remote_by_pkg.get(item["pkg"])
    if remote_item is not None and item["code"] < remote_item["code"]:
        module = pkg_to_module(item["pkg"])
        skipped_downgrades.add(module)
        print(
            "Skipping downgrade for "
            f"{module}: local code {item['code']} < remote code {remote_item['code']}"
        )
        continue

    filtered_local_index.append(item)

local_index = filtered_local_index

# Extensions that still exist in repo branch but no longer exist in source tree
stale_modules = set()
if existing_modules is not None and len(existing_modules) > 0:
    stale_modules = remote_modules - existing_modules
    if stale_modules:
        print(f"Removing stale modules not found in source tree: {sorted(stale_modules)}")

to_delete = list((set(to_delete) | stale_modules) - skipped_downgrades)
# Preserve any module that failed isolated build in this run (never delete its last good APK/icon/index entry)
failed_modules_raw = os.environ.get("FAILED_MODULES_JSON", "[]").strip() or "[]"
failed_modules = {str(m) for m in json.loads(failed_modules_raw) if isinstance(m, str) and m}
if failed_modules:
    for mod in sorted(failed_modules):
        print(f"PRESERVED_FAILED_MODULE={mod}")
to_delete = [m for m in to_delete if m not in failed_modules]
# Absolute protection: PT-BR modules are NEVER pruned or deleted from catalog
to_delete = [m for m in to_delete if not m.startswith("pt.")]


# Delete old files
for module in to_delete:
    apk_name = f"aniyomi-{module}-v*.apk"
    icon_name = f"eu.kanade.tachiyomi.animeextension.{module}.png"
    for file in REMOTE_REPO.joinpath("apk").glob(apk_name):
        print(f"Removing old APK: {file.name}")
        file.unlink(missing_ok=True)
    for file in REMOTE_REPO.joinpath("icon").glob(icon_name):
        print(f"Removing old Icon: {file.name}")
        file.unlink(missing_ok=True)

# Copy APKs
remote_apk_dir = REMOTE_REPO.joinpath("apk")
remote_apk_dir.mkdir(exist_ok=True)
local_apks = {item["apk"] for item in local_index}
for file in LOCAL_REPO.joinpath("apk").glob("*"):
    if file.name not in local_apks:
        continue
    shutil.copy2(file, remote_apk_dir / file.name)

# Copy Icons
remote_icon_dir = REMOTE_REPO.joinpath("icon")
remote_icon_dir.mkdir(exist_ok=True)
local_icons = {f"{item['pkg']}.png" for item in local_index}
for file in LOCAL_REPO.joinpath("icon").glob("*"):
    if file.name not in local_icons:
        continue
    shutil.copy2(file, remote_icon_dir / file.name)


# Build final index: map by package name to eliminate any duplicates
to_delete_set = set(to_delete)
index_by_pkg = {}
for item in remote_index:
    if pkg_to_module(item["pkg"]) not in to_delete_set:
        index_by_pkg[item["pkg"]] = item

# Overwrite/insert with freshly built local items (skipping any module explicitly marked failed)
for item in local_index:
    if pkg_to_module(item["pkg"]) in failed_modules:
        print(f"SKIPPED_FAILED_MODULE_ARTIFACT={pkg_to_module(item['pkg'])}")
        continue
    index_by_pkg[item["pkg"]] = item

index = sorted(index_by_pkg.values(), key=lambda x: x["pkg"])
for item in index:
    module = pkg_to_module(item["pkg"])
    if torrent_modules is not None:
        if module in torrent_modules:
            # Anikku and Aniyomi legacy JSON expect torrent as Int (0/1), not bool
            item["torrent"] = 1
        else:
            item.pop("torrent", None)

    src_meta = source_metadata.get(module)
    if src_meta:
        if "name" in src_meta:
            item["name"] = src_meta["name"]
        if "contentWarning" in src_meta:
            cw = src_meta["contentWarning"]
            item["contentWarning"] = cw
            item["nsfw"] = 1 if cw in {"MIXED", "NSFW"} else 0

    if "contentWarning" not in item:
        item["contentWarning"] = "NSFW" if item.get("nsfw") == 1 else "SAFE"

# Garbage Collection: Remove any APK or Icon that is not in the final index
valid_apks = {item["apk"] for item in index}
valid_icons = {f"{item['pkg']}.png" for item in index}

for file in remote_apk_dir.glob("*"):
    if file.name not in valid_apks:
        print(f"Garbage collection: Removing unindexed APK {file.name}")
        file.unlink(missing_ok=True)

for file in remote_icon_dir.glob("*"):
    if file.name not in valid_icons:
        print(f"Garbage collection: Removing unindexed Icon {file.name}")
        file.unlink(missing_ok=True)

# Save files
with REMOTE_REPO.joinpath("index.json").open("w", encoding="utf-8") as index_file:
    json.dump(index, index_file, ensure_ascii=False, indent=2)

for item in index:
    item.pop("contentWarning", None)
    for source in item["sources"]:
        source.pop("versionId", None)

with REMOTE_REPO.joinpath("index.min.json").open("w", encoding="utf-8") as index_min_file:
    json.dump(index, index_min_file, ensure_ascii=False, separators=(",", ":"))

with REMOTE_REPO.joinpath("index.html").open("w", encoding="utf-8") as index_html_file:
    index_html_file.write('<!DOCTYPE html>\n<html>\n<head>\n<meta charset="UTF-8">\n<title>apks</title>\n</head>\n<body>\n<pre>\n')
    existing_apks = {f.name for f in remote_apk_dir.glob("*.apk") if f.stat().st_size > 0}
    for entry in index:
        if entry.get("apk") in existing_apks:
            apk_escaped = 'apk/' + html.escape(entry["apk"])
            name_escaped = html.escape(entry["name"])
            index_html_file.write(f'<a href="{apk_escaped}">{name_escaped}</a>\n')
    index_html_file.write('</pre>\n</body>\n</html>\n')

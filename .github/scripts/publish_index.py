import gzip
import html
import json
import os
import sys
from pathlib import Path

REPO_NAME = "bigExtensions"
BADGE_LABEL = "BIG"
PACKAGE_PREFIX = "eu.kanade.tachiyomi.extension."
ICON_FILE = "res/mipmap-xhdpi/ic_launcher.png"
CONTENT_WARNINGS = [
    "CONTENT_WARNING_UNSPECIFIED",
    "CONTENT_WARNING_SAFE",
    "CONTENT_WARNING_MIXED",
    "CONTENT_WARNING_NSFW",
]
OUTDATED_APP_MESSAGE = "Atualize o app para instalar as extensões"


def varint(value):
    value &= (1 << 64) - 1
    out = bytearray()
    while value > 0x7F:
        out.append(value & 0x7F | 0x80)
        value >>= 7
    out.append(value)
    return bytes(out)


def field(number, wire_type, payload):
    return varint(number << 3 | wire_type) + payload


def message(number, payload):
    return field(number, 2, varint(len(payload)) + payload)


def text(number, value):
    return message(number, value.encode("utf-8")) if value else b""


def integer(number, value):
    return field(number, 0, varint(value)) if value else b""


def encode_source(source):
    return (
        integer(1, int(source["id"]))
        + text(2, source.get("name", ""))
        + text(3, source.get("language", ""))
        + text(4, source.get("homeUrl", ""))
        + b"".join(message(5, url.encode("utf-8")) for url in source.get("mirrorUrls", []))
        + text(7, source.get("message", ""))
    )


def encode_resources(resources):
    return (
        text(1, resources.get("apkUrl", ""))
        + text(2, resources.get("iconUrl", ""))
        + text(501, resources.get("jarUrl", ""))
    )


def encode_extension(extension):
    return (
        text(1, extension["name"])
        + text(2, extension["packageName"])
        + message(3, encode_resources(extension["resources"]))
        + text(4, extension.get("extensionLib", ""))
        + integer(5, int(extension.get("versionCode", 0)))
        + text(6, extension.get("versionName", ""))
        + integer(7, CONTENT_WARNINGS.index(extension.get("contentWarning", CONTENT_WARNINGS[0])))
        + b"".join(message(8, encode_source(source)) for source in extension.get("sources", []))
    )


def encode_index(index):
    contact = index["contact"]
    extensions = index["extensionList"]["extensions"]
    return (
        text(1, index["name"])
        + text(2, index["badgeLabel"])
        + text(3, index["signingKey"])
        + message(4, text(1, contact["website"]) + text(2, contact.get("discord", "")))
        + message(101, b"".join(message(1, encode_extension(extension)) for extension in extensions))
    )


def icon_url(source_dir, icon_base_url, module, theme):
    candidates = [f"src/{module.replace('.', '/')}/{ICON_FILE}"]
    if theme:
        candidates.append(f"lib-multisrc/{theme}/{ICON_FILE}")
    for candidate in candidates:
        if (source_dir / candidate).exists():
            return f"{icon_base_url}/{candidate}"
    return f"{icon_base_url}/core/src/main/{ICON_FILE}"


def built_extension(info_file, source_dir, icon_base_url, release_base_url):
    info = json.loads(info_file.read_text(encoding="utf-8"))
    build_dir = info_file.parent
    file_name = f"tachiyomi-{info['module']}-v{info['versionName']}"
    for asset in (build_dir / f"outputs/apk/release/{file_name}.apk", build_dir / f"outputs/jar/release/{file_name}.jar"):
        if not asset.exists():
            raise FileNotFoundError(f"{info['packageName']}: {asset} was not built")

    sources = []
    for source in info["sources"]:
        entry = {
            "id": str(source["id"]),
            "name": source["name"],
            "language": source["lang"],
            "homeUrl": source["baseUrl"],
        }
        if source.get("mirrorUrls"):
            entry["mirrorUrls"] = source["mirrorUrls"]
        sources.append(entry)

    return {
        "name": info["name"],
        "packageName": info["packageName"],
        "resources": {
            "apkUrl": f"{release_base_url}/{file_name}.apk",
            "iconUrl": icon_url(source_dir, icon_base_url, info["module"], info.get("theme")),
            "jarUrl": f"{release_base_url}/{file_name}.jar",
        },
        "extensionLib": info["extensionLib"],
        "versionCode": str(info["versionCode"]),
        "versionName": info["versionName"],
        "contentWarning": CONTENT_WARNINGS[info["contentWarning"]],
        "sources": sources,
    }


def module_exists(source_dir, package_name):
    module = package_name.removeprefix(PACKAGE_PREFIX)
    return (source_dir / "src" / module.replace(".", "/") / "build.gradle.kts").exists()


def write_json(path, value, ensure_ascii=True):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=ensure_ascii) + "\n", encoding="utf-8")


def main():
    source_dir = Path(sys.argv[1]).resolve()
    repo_dir = Path(sys.argv[2]).resolve()
    release_tag = sys.argv[3]
    repository = os.environ["GITHUB_REPOSITORY"]
    signing_key = os.environ.get("SIGNING_KEY_FINGERPRINT", "")
    if not signing_key:
        print("SIGNING_KEY_FINGERPRINT not set, the index is left untouched")
        return

    website = f"https://github.com/{repository}"
    icon_base_url = f"https://cdn.jsdelivr.net/gh/{repository}@main"
    release_base_url = f"{website}/releases/download/{release_tag}"

    index_path = repo_dir / "index.json"
    published = []
    if index_path.exists():
        published = json.loads(index_path.read_text(encoding="utf-8"))["extensionList"]["extensions"]

    built = [
        built_extension(info_file, source_dir, icon_base_url, release_base_url)
        for info_file in source_dir.glob("src/*/*/build/keiyoushi-source-info.json")
    ]
    built_packages = {extension["packageName"] for extension in built}
    kept = [
        extension
        for extension in published
        if extension["packageName"] not in built_packages and module_exists(source_dir, extension["packageName"])
    ]
    extensions = sorted(kept + built, key=lambda extension: extension["packageName"])

    index = {
        "name": REPO_NAME,
        "badgeLabel": BADGE_LABEL,
        "signingKey": signing_key,
        "contact": {"website": website},
        "extensionList": {"extensions": extensions},
    }
    write_json(index_path, index)
    (repo_dir / "index.pb").write_bytes(gzip.compress(encode_index(index), mtime=0))

    write_json(
        repo_dir / "repo.json",
        {
            "index_v2": f"{website}/raw/repo/index.pb",
            "meta": {
                "name": REPO_NAME,
                "shortName": BADGE_LABEL,
                "website": website,
                "signingKeyFingerprint": signing_key,
            },
        },
    )
    write_json(
        repo_dir / "index.min.json",
        [
            {
                "name": OUTDATED_APP_MESSAGE,
                "pkg": f"{PACKAGE_PREFIX}all.outdatedapp",
                "apk": "tachiyomi-all.outdatedapp-v1.4.1.apk",
                "lang": "all",
                "code": 1,
                "version": "1.4.1",
                "nsfw": 0,
                "sources": [{"name": OUTDATED_APP_MESSAGE, "lang": "all", "id": "1", "baseUrl": website}],
            },
        ],
        ensure_ascii=False,
    )

    links = "".join(
        f'<a href="{html.escape(extension["resources"]["apkUrl"])}">{html.escape(extension["name"])}</a>\n'
        for extension in extensions
    )
    (repo_dir / "index.html").write_text(
        '<!DOCTYPE html>\n<html>\n<head>\n<meta charset="UTF-8">\n<title>apks</title>\n</head>\n<body>\n<pre>\n'
        f"{links}</pre>\n</body>\n</html>\n",
        encoding="utf-8",
    )
    replaced = sum(1 for extension in published if extension["packageName"] in built_packages)
    print(f"{len(built)} built, {len(kept)} kept, {len(published) - len(kept) - replaced} removed")


if __name__ == "__main__":
    main()

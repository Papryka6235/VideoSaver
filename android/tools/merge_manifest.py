#!/usr/bin/env python3
"""Laczy manifest aplikacji z manifestami AAR zaleznosci (uproszczony
odpowiednik manifest mergera Gradle, uzywany w budowaniu recznym).
Uzycie: merge_manifest.py <manifest-aplikacji> <plik-wyjsciowy> <aar...>
"""
import sys, zipfile
import xml.etree.ElementTree as ET

ANDROID = "http://schemas.android.com/apk/res/android"
TOOLS = "http://schemas.android.com/tools"
ET.register_namespace("android", ANDROID)
ET.register_namespace("tools", TOOLS)
APP_ID = "pl.antoni.videosaver"

def q(ns, tag):
    return f"{{{ns}}}{tag}"

def clean(elem):
    """Usuwa atrybuty tools:* i podmienia ${applicationId}."""
    for key in list(elem.attrib):
        if key.startswith(f"{{{TOOLS}}}"):
            del elem.attrib[key]
        elif isinstance(elem.attrib[key], str):
            elem.attrib[key] = elem.attrib[key].replace("${applicationId}", APP_ID)
    for child in elem:
        clean(child)
    return elem

def main():
    app_manifest, out_path, aars = sys.argv[1], sys.argv[2], sys.argv[3:]
    tree = ET.parse(app_manifest)
    root = tree.getroot()
    root.set("package", APP_ID)
    app_el = root.find("application")

    removed_perm = set()
    for el in list(root.findall("uses-permission")):
        if el.get(q(TOOLS, "node")) == "remove":
            removed_perm.add(el.get(q(ANDROID, "name")))
            root.remove(el)
    seen_perm = {el.get(q(ANDROID, "name")) for el in root.findall("uses-permission")} | removed_perm
    # Wpisy <application> z tools:node="remove" (np. StartAppInitProvider):
    # usuwamy z manifestu aplikacji i blokujemy doklejenie z bibliotek.
    seen_app = set()
    for el in list(app_el):
        key = (el.tag, el.get(q(ANDROID, "name")))
        seen_app.add(key)
        if el.get(q(TOOLS, "node")) == "remove":
            app_el.remove(el)
    queries_el = root.find("queries")

    for aar in aars:
        try:
            with zipfile.ZipFile(aar) as z:
                data = z.read("AndroidManifest.xml")
        except Exception:
            continue
        lib_root = ET.fromstring(data)
        for el in lib_root:
            if el.tag == "uses-permission":
                if el.get(q(TOOLS, "node")) == "remove":
                    continue
                name = el.get(q(ANDROID, "name"))
                if name not in seen_perm:
                    seen_perm.add(name)
                    root.insert(list(root).index(app_el), clean(el))
            elif el.tag == "queries":
                if queries_el is None:
                    queries_el = ET.Element("queries")
                    root.insert(list(root).index(app_el), queries_el)
                for child in el:
                    queries_el.append(clean(child))
            elif el.tag == "application":
                for child in el:
                    key = (child.tag, child.get(q(ANDROID, "name")))
                    if key not in seen_app:
                        seen_app.add(key)
                        app_el.append(clean(child))
            # uses-sdk / uses-feature z bibliotek pomijamy (minSdk aplikacji = 26)

    tree.write(out_path, encoding="utf-8", xml_declaration=True)
    print(f"manifest polaczony: {len(seen_perm)} uprawnien, "
          f"{len(list(app_el))} wpisow w <application>")

if __name__ == "__main__":
    main()

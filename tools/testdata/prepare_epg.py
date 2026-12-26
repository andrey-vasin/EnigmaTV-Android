"""Собирает локальную SQLite-программу для эмулятора из тестового XMLTV."""
from pathlib import Path
import gzip
import sqlite3
import time
from datetime import datetime
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parent
out = root / "emulator-full-epg.db"
out.unlink(missing_ok=True)
con = sqlite3.connect(out)
con.execute("create table ch(id text, name text)")
con.execute("create table ev(ch text, start integer, end integer, title text, descr text)")
channels = []
events = []
with gzip.open(root / "out" / "epg.xml.gz", "rb") as stream:
    for event, node in ET.iterparse(stream, events=("end",)):
        if node.tag == "channel":
            channels.append((node.attrib["id"], node.findtext("display-name", "")))
        elif node.tag == "programme":
            fmt = "%Y%m%d%H%M%S %z"
            start = int(datetime.strptime(node.attrib["start"], fmt).timestamp())
            end = int(datetime.strptime(node.attrib["stop"], fmt).timestamp())
            events.append((node.attrib["channel"], start, end, node.findtext("title", ""), node.findtext("desc", "")))
        else:
            continue
        node.clear()
con.executemany("insert into ch values(?,?)", channels)
con.executemany("insert into ev values(?,?,?,?,?)", events)
con.execute("create index ev_i on ev(ch, start)")
con.execute("create index ev_s on ev(start)")
con.execute("pragma user_version = 1")
con.commit()
print(f"{len(channels)} каналов, {len(events)} передач, {out.stat().st_size} байт")
con.close()

prefs = ET.parse(root / "emulator-current-prefs.xml")
map_node = prefs.getroot()
for tag, name, value in (
    ("long", "epgTime", str(int(time.time() * 1000))),
    ("string", "epgFor", "http://10.0.2.2:8099/epg.xml.gz#60"),
):
    node = map_node.find(f"{tag}[@name='{name}']")
    if node is None:
        node = ET.SubElement(map_node, tag, name=name)
    if tag == "string":
        node.text = value
    else:
        node.set("value", value)
prefs.write(root / "emulator-full-prefs.xml", encoding="utf-8", xml_declaration=True)

"""Android TV visual checks. Always use an isolated E2TV AVD, never a physical TV."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import tempfile
from PIL import Image, ImageChops, ImageDraw, ImageStat

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build" / "visual"
BASE = ROOT / ".visual-approved"
PACKAGE = "ru.e2tv.visual"
SERIAL = "emulator-5570"
QUICK = ["MX_Titanium_C", "OttPlay Classic", "Mosaic"]
PAGES = dict(menu="Главное меню", setup="Предпросмотр в списке", list="Каналы",
             preview="Первое ОК", actions="Действия", guide="Программа", archive="Запись",
             pause="Меню записи")
MODES = ["Только стрелки", "Цифры", "Цветные", "Цифры и цветные"]


def capture(raw, full):
    sdk = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
    binary = sdk / "platform-tools/adb.exe"

    def adb(*args, timeout=60):
        proc = subprocess.run([binary, "-s", SERIAL, *args], stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, encoding="utf-8", errors="replace", timeout=timeout)
        if proc.returncode:
            raise RuntimeError(proc.stdout.strip())
        return proc.stdout.strip()

    if adb("emu","avd","name").splitlines()[0].strip() != "E2TV":
        raise RuntimeError("Only E2TV on emulator-5570 is allowed")
    apk = ROOT / "app/build/outputs/apk/debug"
    if json.loads((apk / "output-metadata.json").read_text("utf-8"))["applicationId"] != PACKAGE:
        raise RuntimeError("Build with gradlew -PvisualAudit :app:assembleDebug first")
    if "Success" not in adb("install","-r",str(apk / "app-debug.apk"), timeout=180):
        raise RuntimeError("Installation failed")
    if "Success" not in adb("shell","pm","clear",PACKAGE):
        raise RuntimeError("Cannot reset the isolated test profile")
    remote = "/sdcard/Android/data/" + PACKAGE + "/files/audit"
    adb("shell","am","start","-W","-n",PACKAGE+"/ru.e2tv.MainActivity",
        "--es","audit","visual-full" if full else "visual")
    deadline = time.monotonic() + (2400 if full else 240)
    while time.monotonic() < deadline:
        time.sleep(2)
        if adb("shell","if [ -f "+remote+"/done ]; then cat "+remote+"/done; fi").isdigit():
            break
        if not adb("shell","pidof "+PACKAGE+" || true"):
            raise RuntimeError("Visual app stopped. Check adb logcat for ru.e2tv.visual")
    else:
        raise TimeoutError("Visual run incomplete")
    raw.mkdir(parents=True, exist_ok=True)
    adb("shell","am","force-stop",PACKAGE)
    # Pull to a local temporary directory. ADB serialises file operations on network shares.
    with tempfile.TemporaryDirectory(prefix="e2tv-visual-") as tmp:
        adb("pull",remote+"/.",tmp,timeout=480)
        frames = list(Path(tmp).glob("frame*.jpg"))
        if int((Path(tmp)/"done").read_text()) != len(frames):
            raise RuntimeError("Not all screenshots were transferred")
        for file in (raw/"done", raw/"frames.jsonl", raw.parent/"index.html",raw.parent/"results.json"):
            file.unlink(missing_ok=True)
        for folder in (raw,raw.parent/"marks"):
            for path in folder.glob("frame*.jpg"):
                if path.stem[5:].isdigit() and (folder != raw or not (Path(tmp)/path.name).is_file()):
                    path.unlink()
        with ThreadPoolExecutor(max_workers=6) as pool:
            list(pool.map(lambda p: shutil.copyfile(p, raw/p.name), frames))
        for filename in ("frames.jsonl","done"):
            shutil.copyfile(Path(tmp)/filename, raw/filename)


def expected(full):
    skins = sorted(p.parent.name for p in (ROOT/"app/src/main/assets/skins").glob("*/skin.xml"))
    if len(skins) != 46:
        raise RuntimeError("Review skin inventory: expected 46, got "+str(len(skins)))
    for skin in skins if full else QUICK:
        for scale in range(70,131,10) if full else (70,100,130):
            for page in PAGES:
                yield skin, scale, page
            if scale == 100:
                for i in range(4):
                    yield skin, scale, "remote"+str(i)
                    yield skin, scale, "groups"+str(i)
                    yield skin, scale, "keys"+str(i)
                    yield skin, scale, "move"+str(i)


def overlay_start(boxes, page):
    # Some skins draw a second window without emitting the XML dim marker.
    # Text can intersect between windows but must not overlap inside either one.
    for idx, box in enumerate(boxes):
        text = box[5].strip()
        if page == "actions" and text == "▲":
            return idx
        if page.startswith("groups") and text == "Выбор категории":
            return idx
        if page.startswith("move") and "Переместить" in text:
            return idx - 1 if idx and boxes[idx-1][4] in ("1", "↑") else idx
    return None


def check_text(boxes, page=""):
    problems = {}
    seen = []
    overlay = overlay_start(boxes, page)
    for idx,(x,y,r,b,drawn,full) in enumerate(boxes):
        if idx == overlay:
            seen.clear()
        rect = (x,y,r,b)
        if min(x,y) < -2 or r > 1922 or b > 1082:
            problems.setdefault("За краем экрана · "+drawn[:35],rect)
        if drawn.strip() != full.strip() and full.strip() in (
                "Предпросмотр в списке","по ОК","Настройки","Списки каналов","Пауза","Категории"):
            problems.setdefault("Обрезано · "+full,rect)
        if len(drawn.strip())<3 or r<=x or b<=y:
            continue
        for a,t,c,d,label in seen:
            w = min(c,r)-max(a,x)
            h = min(d,b)-max(t,y)
            if w > 5 and h > 4 and label != drawn and w*h > .14*min((r-x)*(b-y),(c-a)*(d-t)):
                problems.setdefault("Возможное наложение · "+label[:24]+" / "+drawn[:24],
                                    (min(a,x),min(t,y),max(c,r),max(d,b)))
        seen.append((x,y,r,b,drawn))
    return problems


def compare(image, reference):
    if image.size != reference.size:
        return "Изменился размер", (0,0,*image.size)
    diff = ImageChops.difference(image,reference)
    red, green, blue = diff.split()
    mask = ImageChops.lighter(red, ImageChops.lighter(green,blue)).point(lambda p: 255 if p>20 else 0)
    count = mask.histogram()[255]
    if count > 100:
        return f"Изменено пикселей · {count}", mask.getbbox()
    return None

def label(page):
    if page in PAGES:
        return PAGES[page]
    for k,v in (("groups","Категории"),("remote","Кнопки программы"),
                ("keys","Кнопки списка"),("move","Перемещение")):
        if page.startswith(k):
            return v+" · "+MODES[int(page[-1])]
    return page


def inspect(raw, dest, full):
    records = [json.loads(line) for line in (raw/"frames.jsonl").read_text("utf-8").splitlines()]
    frames = {}
    errors = []
    for entry in records:
        key = entry["skin"],entry["scale"],entry["page"]
        if key[-1]=="error":
            errors.append(" · ".join([key[0],str(key[1]),*entry["issues"]]))
        elif key in frames:
            errors.append("Дублирование · "+str(key))
        else:
            frames[key] = entry
    if len(frames)!=int((raw/"done").read_text()):
        errors.append("Не совпало число полученных снимков")
    wanted = list(expected(full))
    if set(frames)-set(wanted):
        errors.append("Неожиданные экраны · "+str(len(set(frames)-set(wanted))))
    (dest/"marks").mkdir(exist_ok=True)

    def inspect_case(key):
        name,scale,page = key
        entry = frames.get(key)
        row = dict(skin=name,scale=scale,page=label(page),id=page,issues=[],warnings=[],ref="",img="",marked="")
        if not entry:
            row["issues"].append("Нет снимка")
            return row
        file = raw / entry["file"]
        if not file.is_file() or file.parent!=raw:
            row["issues"].append("Файл снимка отсутствует")
            return row
        row["img"]="raw/"+file.name
        row["issues"].extend(entry["issues"])
        ref = BASE / name / f"{scale}-{page}.jpg"
        marks = check_text(entry["boxes"], page)
        has_ref = ref.is_file()
        row["warnings"]=list(marks)
        with Image.open(file) as im:
            original_size = im.size
            if not marks and not has_ref:
                im.draft("RGB", (96,54))
            if original_size!=(1920,1080) or not entry["boxes"] or max(ImageStat.Stat(im.resize((96,54))).stddev)<2:
                row["issues"].append("Пустой экран или неправильный размер")
            if has_ref:
                row["ref"]=os.path.relpath(ref, dest).replace(os.sep, "/")
                with Image.open(ref) as approved:
                    issue=compare(im,approved)
                    if issue:
                        row["issues"].append(issue[0])
                        marks[issue[0]]=issue[1]
            if marks:
                pen = ImageDraw.Draw(im)
                for x,y,r,b in marks.values():
                    left, top = max(0,min(1908,x-3)), max(0,min(1068,y-3))
                    pen.rectangle((left,top,max(left+10,min(1919,r+3)),max(top+10,min(1079,b+3))),outline="#ff304c",width=4)
                row["marked"]="marks/"+file.name
                im.save(dest/row["marked"],quality=90)
        return row

    def checked(key):
        try:
            return inspect_case(key)
        except OSError as err:
            name,scale,page = key
            return dict(skin=name,scale=scale,page=label(page),id=page,
                        issues=["Не удалось прочитать снимок · "+str(err)],warnings=[],ref="",img="",marked="")

    with ThreadPoolExecutor(max_workers=6) as pool:
        rows = list(pool.map(checked, wanted))
    result = dict(full=full,rows=rows,errors=errors)
    (dest/"results.json").write_text(json.dumps(result,ensure_ascii=False),encoding="utf-8")
    template=(ROOT/"tools/visual.html").read_text(encoding="utf-8")
    report=dest/"index.html"
    report.write_text(template.replace("/*DATA*/",json.dumps(result,ensure_ascii=False).replace("<",r"\u003c")),encoding="utf-8")
    bad=sum(bool(x["issues"]) for x in rows)
    print(report)
    received=sum(bool(x["img"]) for x in rows)
    print(f'{received}/{len(wanted)} frames, {bad} with errors, '
          f'{sum(bool(x["warnings"]) for x in rows)} to inspect, {sum(bool(x["ref"]) for x in rows)} compared')
    for error in errors[:6]:
        print(error)
    return 2 if errors or any(not r["img"] for r in rows) or set(frames)!=set(wanted) else 1 if bad else 0


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--full",action="store_true")
    parser.add_argument("--report-only",action="store_true")
    parser.add_argument("--approve",nargs=3,metavar=("SKIN","SCALE","PAGE"))
    args=parser.parse_args()
    dest = OUT / ("full" if args.full else "quick")
    raw = dest / "raw"
    if args.approve:
        if args.report_only:
            parser.error("Choose either --approve or --report-only")
        skin,scale,page=args.approve
        if (skin,int(scale),page) not in set(expected(args.full)):
            parser.error("Unknown case")
        data=json.loads((dest/"results.json").read_text(encoding="utf-8"))
        row=next(x for x in data["rows"] if (x["skin"],x["scale"],x["id"])==(skin,int(scale),page))
        if data["errors"] or any(not x.startswith("Изменено пикселей") for x in row["issues"]):
            parser.error("Cannot approve a broken case")
        target=BASE/skin/f"{int(scale)}-{page}.jpg"
        target.parent.mkdir(exist_ok=True,parents=True)
        shutil.copyfile(dest/row["img"],target)
        print(target)
        return 0
    if not args.report_only:
        capture(raw,args.full)
    return inspect(raw,dest,args.full)


if __name__=="__main__":
    sys.exit(main())
